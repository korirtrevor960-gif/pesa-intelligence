package ke.pesa.intelligence.core.parser

import ke.pesa.intelligence.core.model.ParsedTransaction
import java.security.MessageDigest

/**
 * Deduplication keys. The M-Pesa reference is the primary key; the fingerprint is the
 * fallback for any record without one (and a second safety net for those with one).
 */
data class DedupKey(val reference: String?, val fingerprint: String)

object Dedup {
    fun keyFor(tx: ParsedTransaction): DedupKey {
        val minute = tx.occurredAt?.let { it.epochSecond / 60 }?.toString() ?: "?"
        val material = listOf(
            tx.type.name,
            tx.amount.cents.toString(),
            minute,
            tx.counterpartyPhone.orEmpty(),
            tx.counterpartyName.orEmpty().uppercase(),
            tx.merchantName.orEmpty().uppercase(),
            tx.till.orEmpty(),
            tx.paybill.orEmpty(),
            tx.accountRef.orEmpty(),
            tx.reportedBalance?.cents?.toString().orEmpty(),
        ).joinToString("|")
        return DedupKey(tx.reference, sha256(material))
    }

    /** Fingerprint of a raw message, used for messages that could not be parsed. */
    fun messageFingerprint(sms: IncomingSms): String =
        sha256(sms.sender.trim().uppercase() + "|" + sms.body.trim().replace(Regex("\\s+"), " "))

    private fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
}
