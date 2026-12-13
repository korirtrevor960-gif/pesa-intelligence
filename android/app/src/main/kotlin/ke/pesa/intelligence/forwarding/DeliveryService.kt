package ke.pesa.intelligence.forwarding

import ke.pesa.intelligence.core.webhook.DeliveryOutcome
import ke.pesa.intelligence.core.webhook.DeliveryProcessor
import ke.pesa.intelligence.core.webhook.FailureClass
import ke.pesa.intelligence.core.webhook.HttpResult
import ke.pesa.intelligence.core.webhook.HttpSender
import ke.pesa.intelligence.core.webhook.Idempotency
import ke.pesa.intelligence.core.webhook.Json
import ke.pesa.intelligence.core.webhook.JStr
import ke.pesa.intelligence.core.webhook.OutboxItem
import ke.pesa.intelligence.core.webhook.PayloadBuilder
import ke.pesa.intelligence.core.webhook.RetryPolicy
import ke.pesa.intelligence.core.webhook.WebhookConfig
import ke.pesa.intelligence.core.webhook.jsonObject
import ke.pesa.intelligence.data.db.AppDatabase
import ke.pesa.intelligence.data.db.DeliveryLogEntity
import ke.pesa.intelligence.data.db.OutboxStatus
import java.time.Instant
import java.util.UUID

data class EndpointTestResult(val ok: Boolean, val message: String)

/** Works through the persistent outbox. A transaction is never lost because an endpoint is down. */
class DeliveryService(
    private val db: AppDatabase,
    private val webhooks: WebhookRepository,
    private val sender: HttpSender,
    private val deviceId: () -> String,
    private val reschedule: (delayMillis: Long) -> Unit,
    private val clock: () -> Instant = { Instant.now() },
) {
    private val policy = RetryPolicy()

    suspend fun runDue() {
        val outbox = db.outbox()
        val configs = webhooks.configs().associateBy { it.id }
        val enabled = configs.values.filter { it.enabled }.map { it.id }
        outbox.releaseStale(clock().toEpochMilli() - STALE_MS, clock().toEpochMilli())

        var processed: Int
        do {
            processed = 0
            for (row in outbox.due(clock().toEpochMilli(), BATCH, enabled)) {
                val config = configs[row.webhookId] ?: continue
                if (outbox.claim(row.id, clock().toEpochMilli()) != 1) continue
                deliver(row.id, row.webhookId, row.transactionId, row.idempotencyKey, row.payload, row.attempts, config)
                processed++
            }
        } while (processed > 0)

        outbox.nextPendingAt(enabled)?.let { next ->
            reschedule((next - clock().toEpochMilli()).coerceAtLeast(0))
        }
    }

    private suspend fun deliver(id: String, webhookId: String, txId: String, key: String, payload: String, attempts: Int, config: WebhookConfig) {
        val start = System.nanoTime()
        val item = OutboxItem(id, webhookId, txId, key, payload, attempts)
        val now = clock()
        val outcome = DeliveryProcessor.attempt(item, config, sender, now, policy, Math.random())
        val ms = (System.nanoTime() - start) / 1_000_000
        val nowMs = now.toEpochMilli()
        val outbox = db.outbox()
        when (outcome) {
            is DeliveryOutcome.Delivered -> {
                outbox.update(id, OutboxStatus.DELIVERED, outcome.attemptNumber, nowMs, outcome.status, null, nowMs)
                log(id, webhookId, outcome.attemptNumber, outcome.status, FailureClass.NONE, ms, null, nowMs)
            }
            is DeliveryOutcome.Retry -> {
                outbox.update(id, OutboxStatus.PENDING, outcome.attemptNumber, outcome.nextAttemptAt.toEpochMilli(), outcome.status, outcome.failure.name, nowMs)
                log(id, webhookId, outcome.attemptNumber, outcome.status, outcome.failure, ms, "Will retry", nowMs)
            }
            is DeliveryOutcome.Dead -> {
                outbox.update(id, OutboxStatus.DEAD, outcome.attemptNumber, nowMs, outcome.status, outcome.failure.name, nowMs)
                log(id, webhookId, outcome.attemptNumber, outcome.status, outcome.failure, ms, outcome.reason, nowMs)
            }
        }
    }

    private suspend fun log(outboxId: String, webhookId: String, attempt: Int, http: Int?, failure: FailureClass, ms: Long, note: String?, at: Long) {
        db.deliveryLog().insert(DeliveryLogEntity(outboxId = outboxId, webhookId = webhookId, at = at, attempt = attempt, httpStatus = http, failureClass = failure.name, durationMs = ms, note = note))
    }

    /** Sends a clearly marked test event containing no transaction data. */
    fun testEndpoint(config: WebhookConfig): EndpointTestResult {
        val now = clock()
        val payload = Json.write(
            jsonObject(
                "schema_version" to JStr(PayloadBuilder.SCHEMA_VERSION),
                "event" to JStr("webhook.test"),
                "event_id" to JStr(UUID.randomUUID().toString()),
                "device_id" to JStr(deviceId()),
                "sent_at" to JStr(now.toString()),
            ),
        )
        val item = OutboxItem("test", config.id, "test", Idempotency.key(config.id, "test-" + now.epochSecond), payload, 0)
        return when (val o = DeliveryProcessor.attempt(item, config.copy(maxAttempts = 1), sender, now, policy)) {
            is DeliveryOutcome.Delivered -> EndpointTestResult(true, "Connected: the endpoint answered HTTP ${o.status}.")
            is DeliveryOutcome.Retry -> EndpointTestResult(false, describe(o.failure, o.status))
            is DeliveryOutcome.Dead -> EndpointTestResult(false, if (o.failure == FailureClass.INVALID_CONFIG) o.reason else describe(o.failure, o.status))
        }
    }

    private fun describe(f: FailureClass, status: Int?): String = when (f) {
        FailureClass.NETWORK -> "Could not reach the endpoint. Check the address and your connection."
        FailureClass.TIMEOUT -> "The endpoint did not answer in time."
        FailureClass.SERVER_ERROR -> "The endpoint reported a server error (HTTP $status)."
        FailureClass.RATE_LIMITED -> "The endpoint is rate limiting requests (HTTP 429)."
        FailureClass.CLIENT_ERROR -> "The endpoint rejected the request (HTTP $status). Check the URL and authentication."
        FailureClass.REDIRECT -> "The endpoint redirected (HTTP $status). Redirects are not followed; use the final URL."
        FailureClass.INVALID_CONFIG -> "The endpoint settings are not valid."
        FailureClass.NONE -> "OK"
    }

    suspend fun retry(outboxId: String): Boolean {
        val changed = db.outbox().retryNow(outboxId, clock().toEpochMilli()) > 0
        if (changed) reschedule(0)
        return changed
    }

    suspend fun retryAllDead(webhookId: String): Int {
        val n = db.outbox().retryAllDead(webhookId, clock().toEpochMilli())
        if (n > 0) reschedule(0)
        return n
    }

    private companion object {
        const val BATCH = 50
        const val STALE_MS = 5 * 60 * 1000L
    }
}
