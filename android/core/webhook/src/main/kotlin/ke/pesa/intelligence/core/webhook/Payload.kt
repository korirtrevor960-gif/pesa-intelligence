package ke.pesa.intelligence.core.webhook

import ke.pesa.intelligence.core.common.Money
import ke.pesa.intelligence.core.common.NairobiTime
import ke.pesa.intelligence.core.common.PhoneMask
import ke.pesa.intelligence.core.model.Categories
import ke.pesa.intelligence.core.model.StoredTransaction
import java.time.Instant

/** Builds the webhook body. Only the minimum transaction data is included. */
object PayloadBuilder {
    const val SCHEMA_VERSION = "1.0"

    /** Placeholders usable in a TEMPLATE payload as {{name}}. */
    val TEMPLATE_FIELDS = listOf(
        "id", "reference", "type", "direction", "amount", "fee", "currency", "occurred_at",
        "counterparty_name", "counterparty_phone", "merchant", "account_ref", "category",
        "balance_reported", "event_id", "device_id", "sent_at", "raw_message",
    )

    fun build(
        tx: StoredTransaction,
        config: WebhookConfig,
        deviceId: String,
        eventId: String,
        now: Instant,
        rawMessage: String? = null,
    ): String = when (config.payloadFormat) {
        PayloadFormat.STANDARD -> Json.write(standard(tx, config, deviceId, eventId, now, rawMessage))
        PayloadFormat.TEMPLATE -> applyTemplate(requireNotNull(config.template) { "Template payload needs a template" }, flatFields(tx, config, deviceId, eventId, now, rawMessage))
    }

    private fun money(m: Money?): JsonValue =
        if (m == null) JNull else jsonObject("value" to JStr(m.toPlainString()), "currency" to JStr("KES"))

    private fun phone(tx: StoredTransaction, config: WebhookConfig): String? =
        tx.counterpartyPhone?.let { if (config.sendFullPhoneNumbers) it else PhoneMask.mask(it) }

    private fun standard(tx: StoredTransaction, config: WebhookConfig, deviceId: String, eventId: String, now: Instant, raw: String?): JObj {
        val counterparty: JsonValue =
            if (tx.counterpartyName == null && tx.counterpartyPhone == null) JNull
            else jsonObject(
                "name" to (tx.counterpartyName?.let { JStr(it) } ?: JNull),
                "phone" to (phone(tx, config)?.let { JStr(it) } ?: JNull),
            )
        val transaction = jsonObject(
            "id" to JStr(tx.id),
            "reference" to (tx.reference?.let { JStr(it) } ?: JNull),
            "type" to JStr(tx.type.name),
            "direction" to JStr(tx.direction.name),
            "amount" to money(tx.amount),
            "fee" to money(tx.fee),
            "occurred_at" to JStr(NairobiTime.isoOffset(tx.occurredAt)),
            "time_estimated" to JBool(tx.timeEstimated),
            "counterparty" to counterparty,
            "merchant" to (tx.merchantName?.let { JStr(it) } ?: JNull),
            "account_ref" to (tx.accountRef?.let { JStr(it) } ?: JNull),
            "category" to JStr(Categories.nameOf(tx.categoryId)),
            "balance_reported" to money(tx.reportedBalance),
        )
        // Raw SMS text is included only with explicit opt-in on this endpoint.
        if (config.includeRawMessage && raw != null) transaction.fields["raw_message"] = JStr(raw)
        return jsonObject(
            "schema_version" to JStr(SCHEMA_VERSION),
            "event" to JStr("transaction.created"),
            "event_id" to JStr(eventId),
            "device_id" to JStr(deviceId),
            "sent_at" to JStr(NairobiTime.isoOffset(now)),
            "transaction" to transaction,
        )
    }

    private fun flatFields(tx: StoredTransaction, config: WebhookConfig, deviceId: String, eventId: String, now: Instant, raw: String?): Map<String, String> =
        mapOf(
            "id" to tx.id,
            "reference" to tx.reference.orEmpty(),
            "type" to tx.type.name,
            "direction" to tx.direction.name,
            "amount" to tx.amount.toPlainString(),
            "fee" to tx.fee?.toPlainString().orEmpty(),
            "currency" to "KES",
            "occurred_at" to NairobiTime.isoOffset(tx.occurredAt),
            "counterparty_name" to tx.counterpartyName.orEmpty(),
            "counterparty_phone" to phone(tx, config).orEmpty(),
            "merchant" to tx.merchantName.orEmpty(),
            "account_ref" to tx.accountRef.orEmpty(),
            "category" to Categories.nameOf(tx.categoryId),
            "balance_reported" to tx.reportedBalance?.toPlainString().orEmpty(),
            "event_id" to eventId,
            "device_id" to deviceId,
            "sent_at" to NairobiTime.isoOffset(now),
            "raw_message" to if (config.includeRawMessage) raw.orEmpty() else "",
        )

    private val PLACEHOLDER = Regex("""\{\{\s*([a-z_]+)\s*}}""")

    /** Replaces {{field}} with the JSON-escaped value. Unknown fields are an error, not silently blank. */
    fun applyTemplate(template: String, fields: Map<String, String>): String =
        PLACEHOLDER.replace(template) { m ->
            val name = m.groupValues[1]
            val value = fields[name] ?: throw IllegalArgumentException("Unknown template field: $name")
            Json.escapeInner(value)
        }

    /** Checks a template: known fields only, and valid JSON once filled with sample values. */
    fun validateTemplate(template: String): String? {
        val unknown = PLACEHOLDER.findAll(template).map { it.groupValues[1] }.firstOrNull { it !in TEMPLATE_FIELDS }
        if (unknown != null) return "Unknown field {{$unknown}}"
        val sample = TEMPLATE_FIELDS.associateWith { "sample" }
        return if (Json.isValid(applyTemplate(template, sample))) null else "Template is not valid JSON after filling in values"
    }
}
