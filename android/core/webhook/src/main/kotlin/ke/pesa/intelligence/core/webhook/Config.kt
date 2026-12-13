package ke.pesa.intelligence.core.webhook

import ke.pesa.intelligence.core.model.TxType

enum class AuthType { NONE, BEARER, CUSTOM_HEADER }
enum class PayloadFormat { STANDARD, TEMPLATE }

/**
 * One configured destination. Secrets ([authToken], [signingSecret], header values) are
 * excluded from [toString] so they cannot leak into logs.
 */
data class WebhookConfig(
    val id: String,
    val name: String,
    val url: String,
    val enabled: Boolean = true,
    val authType: AuthType = AuthType.NONE,
    val authToken: String? = null,
    /** Header name used when [authType] is CUSTOM_HEADER, e.g. "X-Api-Key". */
    val authHeaderName: String? = null,
    val customHeaders: Map<String, String> = emptyMap(),
    /** Empty means all transaction types. */
    val types: Set<TxType> = emptySet(),
    /** Empty means all categories. */
    val categories: Set<String> = emptySet(),
    val payloadFormat: PayloadFormat = PayloadFormat.STANDARD,
    val template: String? = null,
    /** Raw SMS text is only sent when the user has explicitly opted in. Default off. */
    val includeRawMessage: Boolean = false,
    /** Phone numbers are masked unless the user opts in to full numbers. */
    val sendFullPhoneNumbers: Boolean = false,
    val signingSecret: String? = null,
    val allowInsecureLocalHttp: Boolean = false,
    val maxAttempts: Int = 8,
    val timeoutMillis: Long = 15_000,
) {
    override fun toString(): String =
        "WebhookConfig(id=$id, name=$name, url=${UrlPolicy.redact(url)}, enabled=$enabled, auth=$authType, " +
            "types=${types.size}, signed=${signingSecret != null})"
}

object UrlPolicy {
    sealed interface Result {
        data object Ok : Result
        data class Rejected(val reason: String) : Result
    }

    /**
     * HTTPS is required. Plain HTTP is allowed only when the user has enabled it for this
     * endpoint AND the host is loopback or a private network address (local development).
     */
    fun validate(url: String, allowInsecureLocalHttp: Boolean): Result {
        val uri = try { java.net.URI(url.trim()) } catch (e: java.net.URISyntaxException) { return Result.Rejected("Not a valid URL") }
        val scheme = uri.scheme?.lowercase() ?: return Result.Rejected("URL must start with https://")
        val host = uri.host ?: return Result.Rejected("URL has no host")
        if (uri.userInfo != null) return Result.Rejected("Do not put credentials in the URL; use the authentication settings")
        return when (scheme) {
            "https" -> Result.Ok
            "http" -> when {
                !allowInsecureLocalHttp -> Result.Rejected("HTTPS is required. HTTP is only allowed for local development endpoints you explicitly enable")
                isLocalHost(host) -> Result.Ok
                else -> Result.Rejected("HTTP is only allowed for localhost or private-network addresses")
            }
            else -> Result.Rejected("Only https:// URLs are supported")
        }
    }

    fun isLocalHost(host: String): Boolean {
        val h = host.lowercase().trim('[', ']')
        if (h == "localhost" || h == "::1" || h.endsWith(".local")) return true
        val parts = h.split(".")
        if (parts.size != 4 || parts.any { it.toIntOrNull() == null || it.toInt() !in 0..255 }) return false
        val (a, b) = parts[0].toInt() to parts[1].toInt()
        return a == 127 || a == 10 || (a == 192 && b == 168) || (a == 172 && b in 16..31)
    }

    /** URL with any query string removed, for logs and UI (tokens often live in queries). */
    fun redact(url: String): String = url.substringBefore('?').substringBefore('#')
}
