package ke.pesa.intelligence.core.webhook

import ke.pesa.intelligence.core.model.StoredTransaction
import java.security.MessageDigest
import java.time.Duration
import java.time.Instant
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

object Signer {
    /** HMAC-SHA256 hex of "<timestamp>.<body>". Receivers recompute it with the shared secret. */
    fun sign(secret: String, timestampSeconds: Long, body: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        return mac.doFinal("$timestampSeconds.$body".toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }
}

object Idempotency {
    /** Stable per (endpoint, transaction): the same transaction is never sent twice as a new event. */
    fun key(webhookId: String, transactionId: String): String {
        val h = MessageDigest.getInstance("SHA-256").digest("$webhookId|$transactionId".toByteArray()).joinToString("") { "%02x".format(it) }
        return "${h.substring(0, 8)}-${h.substring(8, 12)}-${h.substring(12, 16)}-${h.substring(16, 20)}-${h.substring(20, 32)}"
    }
}

object Filters {
    fun shouldForward(tx: StoredTransaction, config: WebhookConfig): Boolean =
        config.enabled &&
            (config.types.isEmpty() || tx.type in config.types) &&
            (config.categories.isEmpty() || (tx.categoryId ?: "other") in config.categories)
}

enum class FailureClass { NONE, NETWORK, TIMEOUT, SERVER_ERROR, RATE_LIMITED, CLIENT_ERROR, REDIRECT, INVALID_CONFIG }

sealed interface HttpResult {
    data class Response(val status: Int) : HttpResult
    data class Failure(val timeout: Boolean, val message: String) : HttpResult
}

fun interface HttpSender {
    fun post(url: String, headers: Map<String, String>, body: String, timeoutMillis: Long): HttpResult
}

data class RetryPolicy(
    val baseDelay: Duration = Duration.ofSeconds(30),
    val maxDelay: Duration = Duration.ofHours(6),
    /** 0.0 to 1.0: fraction of the delay randomised, to avoid synchronised retries. */
    val jitter: Double = 0.2,
) {
    /** Delay after the [attempt]-th failed attempt (1-based): base * 2^(attempt-1), capped. */
    fun delayAfter(attempt: Int, random: Double = 0.5): Duration {
        val exp = (attempt - 1).coerceIn(0, 30)
        val raw = baseDelay.toMillis().toDouble() * (1L shl exp).toDouble()
        val capped = minOf(raw, maxDelay.toMillis().toDouble())
        val spread = capped * jitter * (random * 2 - 1)
        return Duration.ofMillis((capped + spread).toLong().coerceAtLeast(1))
    }

    fun classify(result: HttpResult): FailureClass = when (result) {
        is HttpResult.Failure -> if (result.timeout) FailureClass.TIMEOUT else FailureClass.NETWORK
        is HttpResult.Response -> when (result.status) {
            in 200..299 -> FailureClass.NONE
            in 300..399 -> FailureClass.REDIRECT
            408, 425 -> FailureClass.TIMEOUT
            429 -> FailureClass.RATE_LIMITED
            in 500..599 -> FailureClass.SERVER_ERROR
            else -> FailureClass.CLIENT_ERROR
        }
    }

    /** Transient failures are retried; permanent ones (bad request, auth, redirect, config) are not. */
    fun isRetryable(c: FailureClass): Boolean =
        c == FailureClass.NETWORK || c == FailureClass.TIMEOUT || c == FailureClass.SERVER_ERROR || c == FailureClass.RATE_LIMITED
}

/** A queued delivery. The payload is frozen at enqueue time so every retry is identical. */
data class OutboxItem(
    val id: String,
    val webhookId: String,
    val transactionId: String,
    val idempotencyKey: String,
    val payload: String,
    val attemptsMade: Int,
)

sealed interface DeliveryOutcome {
    data class Delivered(val status: Int, val attemptNumber: Int) : DeliveryOutcome
    data class Retry(val failure: FailureClass, val status: Int?, val nextAttemptAt: Instant, val attemptNumber: Int) : DeliveryOutcome
    /** Permanently failed or out of attempts: kept for manual retry, never silently dropped. */
    data class Dead(val failure: FailureClass, val status: Int?, val attemptNumber: Int, val reason: String) : DeliveryOutcome
}

object DeliveryProcessor {
    private val RESERVED = setOf("content-type", "idempotency-key", "x-pesa-timestamp", "x-pesa-signature", "host", "content-length")

    fun headers(item: OutboxItem, config: WebhookConfig, now: Instant): Map<String, String> {
        val h = linkedMapOf(
            "Content-Type" to "application/json; charset=utf-8",
            "Idempotency-Key" to item.idempotencyKey,
        )
        config.customHeaders.forEach { (k, v) ->
            if (isSafeHeaderName(k) && k.lowercase() !in RESERVED && isSafeHeaderValue(v)) h[k] = v
        }
        when (config.authType) {
            AuthType.BEARER -> config.authToken?.takeIf { isSafeHeaderValue(it) }?.let { h["Authorization"] = "Bearer $it" }
            AuthType.CUSTOM_HEADER -> {
                val name = config.authHeaderName
                if (name != null && isSafeHeaderName(name) && name.lowercase() !in RESERVED && config.authToken != null && isSafeHeaderValue(config.authToken)) {
                    h[name] = config.authToken
                }
            }
            AuthType.NONE -> Unit
        }
        config.signingSecret?.let {
            val ts = now.epochSecond
            h["X-Pesa-Timestamp"] = ts.toString()
            h["X-Pesa-Signature"] = "sha256=" + Signer.sign(it, ts, item.payload)
        }
        return h
    }

    /** Header names and values must not contain line breaks (header injection). */
    fun isSafeHeaderName(n: String) = n.isNotEmpty() && n.all { it.code in 33..126 && it != ':' }
    fun isSafeHeaderValue(v: String) = v.none { it == '\r' || it == '\n' || it.code == 0 }

    fun attempt(item: OutboxItem, config: WebhookConfig, sender: HttpSender, now: Instant, policy: RetryPolicy = RetryPolicy(), random: Double = 0.5): DeliveryOutcome {
        val number = item.attemptsMade + 1
        val urlCheck = UrlPolicy.validate(config.url, config.allowInsecureLocalHttp)
        if (urlCheck is UrlPolicy.Result.Rejected) {
            return DeliveryOutcome.Dead(FailureClass.INVALID_CONFIG, null, number, urlCheck.reason)
        }
        val result = sender.post(config.url, headers(item, config, now), item.payload, config.timeoutMillis)
        val failure = policy.classify(result)
        val status = (result as? HttpResult.Response)?.status
        if (failure == FailureClass.NONE) return DeliveryOutcome.Delivered(status!!, number)
        if (!policy.isRetryable(failure)) return DeliveryOutcome.Dead(failure, status, number, "Permanent failure: $failure")
        if (number >= config.maxAttempts) return DeliveryOutcome.Dead(failure, status, number, "Gave up after $number attempts")
        return DeliveryOutcome.Retry(failure, status, now.plus(policy.delayAfter(number, random)), number)
    }
}
