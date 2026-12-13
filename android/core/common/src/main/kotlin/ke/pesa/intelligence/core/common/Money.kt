package ke.pesa.intelligence.core.common

import java.util.Locale

/**
 * An amount of money in minor units (cents). Integer arithmetic only: floating point
 * is never used for financial values. Arithmetic overflow throws instead of wrapping.
 */
@JvmInline
value class Money(val cents: Long) : Comparable<Money> {

    operator fun plus(other: Money) = Money(Math.addExact(cents, other.cents))
    operator fun minus(other: Money) = Money(Math.subtractExact(cents, other.cents))
    operator fun unaryMinus() = Money(Math.negateExact(cents))
    override fun compareTo(other: Money): Int = cents.compareTo(other.cents)

    val isNegative: Boolean get() = cents < 0

    /** Plain decimal form such as "1500.00" or "-2.50". Used in webhook payloads. */
    fun toPlainString(): String {
        val sign = if (cents < 0) "-" else ""
        val abs = Math.abs(cents)
        return "$sign${abs / 100}.${(abs % 100).toString().padStart(2, '0')}"
    }

    /** Display form such as "KES 1,500.00". */
    fun format(currency: String = "KES"): String {
        val sign = if (cents < 0) "-" else ""
        val abs = Math.abs(cents)
        val whole = String.format(Locale.US, "%,d", abs / 100)
        return "$sign$currency $whole.${(abs % 100).toString().padStart(2, '0')}"
    }

    companion object {
        val ZERO = Money(0)

        private val CURRENCY_PREFIX = Regex("^(?:ksh|kes)\\.?\\s*", RegexOption.IGNORE_CASE)
        private val AMOUNT = Regex("^(-?)(\\d+|\\d{1,3}(?:,\\d{3})+)(?:\\.(\\d{1,2}))?$")

        /**
         * Strictly parses an amount like "1,500.00", "Ksh1,500.00", "KES 20" or "12.5".
         * Returns null for anything ambiguous (more than 2 decimals, bad thousands
         * separators, empty input, overflow). It never guesses.
         */
        fun parse(text: String): Money? {
            val cleaned = text.trim().replace(CURRENCY_PREFIX, "")
            val match = AMOUNT.matchEntire(cleaned) ?: return null
            val (sign, whole, fraction) = match.destructured
            val wholeValue = whole.replace(",", "").toLongOrNull() ?: return null
            val fractionValue = fraction.padEnd(2, '0').ifEmpty { "00" }.toLong()
            if (wholeValue > (Long.MAX_VALUE - fractionValue) / 100) return null
            val cents = wholeValue * 100 + fractionValue
            return Money(if (sign == "-") -cents else cents)
        }
    }
}
