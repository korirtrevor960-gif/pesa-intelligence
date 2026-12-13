package ke.pesa.intelligence.core.parser

import ke.pesa.intelligence.core.common.Money
import ke.pesa.intelligence.core.common.NairobiTime
import ke.pesa.intelligence.core.model.Confidence
import ke.pesa.intelligence.core.model.ParsedTransaction
import ke.pesa.intelligence.core.model.TxType
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.DateTimeException

/**
 * Deterministic rule-based parser for Safaricom M-Pesa transaction SMS.
 *
 * Results:
 *  - NotMpesa: wrong sender, or not a transaction message (no "<REF> Confirmed").
 *  - Unrecognized: looks like a transaction but no rule understood it, or its amount is invalid.
 *    Callers must store these, never drop them.
 *  - Parsed: fields found in the text. Anything absent stays null.
 */
class DefaultMpesaParser : MpesaParser {

    override val version: String = VERSION

    override fun parse(sms: IncomingSms): ParseResult {
        if (!isMpesaSender(sms.sender)) return ParseResult.NotMpesa
        val body = sms.body.trim()
        if (!TX_MARKER.containsMatchIn(body)) return ParseResult.NotMpesa

        for (rule in RULES) {
            val match = rule.regex.find(body) ?: continue
            return build(rule, match, body)
        }
        return ParseResult.Unrecognized("Transaction-like message matched no parsing rule")
    }

    private fun build(rule: Rule, m: MatchResult, body: String): ParseResult {
        val amount = m.named("amount")?.let { Money.parse(it) }
        if (amount == null || amount.cents <= 0) {
            return ParseResult.Unrecognized("Rule ${rule.id} matched but the amount is missing or invalid")
        }
        val reference = m.named("ref")?.uppercase()
        val occurredAt = parseWhen(m.named("date"), m.named("time"))
        val balance = BALANCE.find(body)?.groupValues?.get(1)?.let { Money.parse(it) }
        val fee = FEE.find(body)?.groupValues?.get(1)?.let { Money.parse(it) }

        val tx = ParsedTransaction(
            reference = reference,
            type = rule.type,
            direction = rule.direction,
            amount = amount,
            occurredAt = occurredAt,
            counterpartyName = m.named("name"),
            counterpartyPhone = m.named("phone")?.let { normalizePhone(it) },
            merchantName = m.named("merchant"),
            till = m.named("till"),
            paybill = null,
            accountRef = m.named("acct"),
            fee = fee,
            fulizaAmount = if (rule.type == TxType.FULIZA_BORROW || rule.type == TxType.FULIZA_REPAYMENT) amount else null,
            fulizaOutstanding = m.named("outstanding")?.let { Money.parse(it) },
            reportedBalance = balance,
            originalReference = m.named("origref")?.uppercase(),
        )

        val confidence = when {
            reference != null && occurredAt != null && balance != null -> Confidence.HIGH
            occurredAt != null || balance != null -> Confidence.MEDIUM
            else -> Confidence.LOW
        }
        return ParseResult.Parsed(tx, confidence, rule.id)
    }

    private fun MatchResult.named(name: String): String? =
        try {
            (groups as MatchNamedGroupCollection)[name]?.value?.trim()?.ifEmpty { null }
        } catch (e: IllegalArgumentException) {
            null // this rule does not define that group
        }

    /** Wall-clock date and time from the SMS, read as Africa/Nairobi. Null if absent or invalid. */
    private fun parseWhen(date: String?, time: String?): Instant? {
        if (date == null || time == null) return null
        return try {
            val (d, mo, yRaw) = date.split("/").map { it.toInt() }
            val year = if (yRaw < 100) 2000 + yRaw else yRaw
            val t = TIME.matchEntire(time.trim()) ?: return null
            var hour = t.groupValues[1].toInt()
            val minute = t.groupValues[2].toInt()
            val pm = t.groupValues[3].equals("PM", ignoreCase = true)
            if (hour !in 1..12) return null
            if (hour == 12) hour = 0
            if (pm) hour += 12
            NairobiTime.fromLocal(LocalDateTime.of(LocalDate.of(year, mo, d), LocalTime.of(hour, minute)))
        } catch (e: DateTimeException) {
            null
        } catch (e: NumberFormatException) {
            null
        }
    }

    private fun normalizePhone(raw: String): String {
        val digits = raw.filter { it.isDigit() }
        return if (digits.startsWith("254") && digits.length == 12) "0" + digits.substring(3) else digits
    }

    companion object {
        /** Cheap sender check used by the SMS receiver to ignore everything that is not M-Pesa. */
        fun isMpesaSender(sender: String): Boolean = sender.trim().replace("-", "").uppercase() == "MPESA"

        /** Bump when rules change so stored messages can be re-parsed. */
        const val VERSION = "2026.12.1"

        private val TX_MARKER = Regex("""\b(?-i:[A-Z0-9]{10})\s+Confirmed""", RegexOption.IGNORE_CASE)
        private val BALANCE = Regex("""M-PESA\s+balance\s+is\s+Ksh\.?\s?([\d,]+(?:\.\d{1,2})?)""", RegexOption.IGNORE_CASE)
        private val FEE = Regex("""Transaction\s+cost,?\s+Ksh\.?\s?([\d,]+(?:\.\d{1,2})?)""", RegexOption.IGNORE_CASE)
        private val TIME = Regex("""(\d{1,2}):(\d{2})\s?([AP]M)""", RegexOption.IGNORE_CASE)
    }
}
