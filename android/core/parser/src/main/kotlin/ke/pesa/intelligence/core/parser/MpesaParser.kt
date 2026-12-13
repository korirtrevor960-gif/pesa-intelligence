package ke.pesa.intelligence.core.parser

import ke.pesa.intelligence.core.model.Confidence
import ke.pesa.intelligence.core.model.ParsedTransaction
import java.time.Instant

/** A raw incoming SMS, independent of any Android type so the parser stays JVM-testable. */
data class IncomingSms(
    val sender: String,
    val body: String,
    val receivedAt: Instant,
)

sealed interface ParseResult {
    /** Recognised and extracted. [ruleId] identifies which rule matched, for diagnostics. */
    data class Parsed(
        val transaction: ParsedTransaction,
        val confidence: Confidence,
        val ruleId: String,
    ) : ParseResult

    /** Looks like an M-Pesa message but no rule understood it. Must be stored, never dropped. */
    data class Unrecognized(val reason: String) : ParseResult

    /** Not an M-Pesa transaction message. Filtered out and not stored. */
    data object NotMpesa : ParseResult
}

interface MpesaParser {
    /** Bumped whenever rules change so stored records can be re-parsed. */
    val version: String

    fun parse(sms: IncomingSms): ParseResult
}
