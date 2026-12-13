package ke.pesa.intelligence.forwarding

import ke.pesa.intelligence.core.model.TxType
import ke.pesa.intelligence.core.webhook.AuthType
import ke.pesa.intelligence.core.webhook.PayloadFormat
import ke.pesa.intelligence.core.webhook.WebhookConfig
import ke.pesa.intelligence.data.db.AppDatabase
import ke.pesa.intelligence.data.db.WebhookEntity
import ke.pesa.intelligence.security.SecretBox
import kotlinx.coroutines.flow.Flow
import org.json.JSONObject

/** Stores webhook configurations. Tokens, signing secrets and custom headers are encrypted at rest. */
class WebhookRepository(private val db: AppDatabase, private val box: SecretBox) {

    fun observeAll(): Flow<List<WebhookEntity>> = db.webhooks().observeAll()

    suspend fun configs(): List<WebhookConfig> = db.webhooks().all().map { toConfig(it) }

    suspend fun config(id: String): WebhookConfig? = db.webhooks().byId(id)?.let { toConfig(it) }

    suspend fun save(config: WebhookConfig, createdAt: Long = System.currentTimeMillis()) {
        val existing = db.webhooks().byId(config.id)
        db.webhooks().upsert(toEntity(config, existing?.createdAt ?: createdAt))
    }

    suspend fun delete(id: String) {
        db.outbox().deleteFor(id)
        db.deliveryLog().deleteFor(id)
        db.webhooks().delete(id)
    }

    fun toConfig(e: WebhookEntity): WebhookConfig {
        val secrets = e.secretsEncrypted?.let { box.decrypt(it) }?.let { runCatching { JSONObject(it) }.getOrNull() }
        val headers = secrets?.optJSONObject("headers")?.let { h -> h.keys().asSequence().associateWith { h.getString(it) } } ?: emptyMap()
        return WebhookConfig(
            id = e.id, name = e.name, url = e.url, enabled = e.enabled,
            authType = runCatching { AuthType.valueOf(e.authType) }.getOrDefault(AuthType.NONE),
            authToken = secrets?.optString("authToken")?.takeIf { it.isNotEmpty() },
            authHeaderName = e.authHeaderName,
            customHeaders = headers,
            types = e.typesCsv.split(',').filter { it.isNotBlank() }.mapNotNull { runCatching { TxType.valueOf(it) }.getOrNull() }.toSet(),
            categories = e.categoriesCsv.split(',').filter { it.isNotBlank() }.toSet(),
            payloadFormat = runCatching { PayloadFormat.valueOf(e.payloadFormat) }.getOrDefault(PayloadFormat.STANDARD),
            template = e.template,
            includeRawMessage = e.includeRaw,
            sendFullPhoneNumbers = e.fullPhones,
            signingSecret = secrets?.optString("signingSecret")?.takeIf { it.isNotEmpty() },
            allowInsecureLocalHttp = e.allowInsecureLocal,
            maxAttempts = e.maxAttempts,
        )
    }

    private fun toEntity(c: WebhookConfig, createdAt: Long): WebhookEntity {
        val secrets = JSONObject().apply {
            c.authToken?.let { put("authToken", it) }
            c.signingSecret?.let { put("signingSecret", it) }
            put("headers", JSONObject(c.customHeaders))
        }
        return WebhookEntity(
            id = c.id, name = c.name, url = c.url.trim(), enabled = c.enabled, authType = c.authType.name,
            authHeaderName = c.authHeaderName, typesCsv = c.types.joinToString(",") { it.name },
            categoriesCsv = c.categories.joinToString(","), payloadFormat = c.payloadFormat.name, template = c.template,
            includeRaw = c.includeRawMessage, fullPhones = c.sendFullPhoneNumbers, allowInsecureLocal = c.allowInsecureLocalHttp,
            maxAttempts = c.maxAttempts, secretsEncrypted = box.encrypt(secrets.toString()), createdAt = createdAt,
        )
    }
}
