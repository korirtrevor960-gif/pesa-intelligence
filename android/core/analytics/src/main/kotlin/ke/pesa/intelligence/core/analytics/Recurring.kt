package ke.pesa.intelligence.core.analytics

import ke.pesa.intelligence.core.common.Money
import ke.pesa.intelligence.core.model.StoredTransaction
import java.time.LocalDate
import java.time.temporal.ChronoUnit

data class RecurringCandidate(
    val key: String,
    val label: String,
    val intervalDays: Int,
    val typicalAmount: Money,
    val occurrences: Int,
    val lastSeen: LocalDate,
    val nextExpected: LocalDate,
    val likelySubscription: Boolean,
    val estimatedMonthlyCost: Money,
)

/** Finds payees paid at a steady interval. Candidates are suggestions; the user confirms them. */
object Recurring {

    fun detect(txs: List<StoredTransaction>, minOccurrences: Int = 3): List<RecurringCandidate> =
        Breakdown.expenses(txs, null, null)
            .filter { payeeKey(it) != null }
            .groupBy { payeeKey(it)!! }
            .mapNotNull { (key, group) -> candidate(key, group, minOccurrences) }
            .sortedByDescending { it.estimatedMonthlyCost.cents }

    private fun payeeKey(tx: StoredTransaction): String? = when {
        tx.merchantName != null -> tx.merchantName!!.uppercase() + (tx.accountRef?.let { "#$it" } ?: "")
        tx.counterpartyPhone != null -> tx.counterpartyPhone!!
        else -> null
    }

    private fun candidate(key: String, group: List<StoredTransaction>, min: Int): RecurringCandidate? {
        val dates = group.map { Analytics.localDate(it) }.distinct().sorted()
        if (dates.size < min) return null
        val gaps = dates.zipWithNext { a, b -> ChronoUnit.DAYS.between(a, b) }
        val interval = median(gaps)
        if (interval !in 5..400) return null
        val tolerance = maxOf(2L, interval * 15 / 100)
        val regular = gaps.count { Math.abs(it - interval) <= tolerance }
        if (regular * 100 < gaps.size * 70) return null

        val amounts = group.map { it.amount.cents }
        val typical = median(amounts)
        val stable = amounts.count { Math.abs(it - typical) * 100 <= typical * 10 } * 100 >= amounts.size * 70
        if (!stable) return null
        val exact = amounts.all { Math.abs(it - typical) * 100 <= typical * 2 }
        val subscriptionInterval = interval in 27..32 || interval in 6..8 || interval in 360..370

        val last = dates.last()
        val monthly = typical * 30 / interval
        return RecurringCandidate(
            key = key,
            label = group.firstNotNullOfOrNull { it.merchantName ?: it.counterpartyName } ?: key,
            intervalDays = interval.toInt(),
            typicalAmount = Money(typical),
            occurrences = dates.size,
            lastSeen = last,
            nextExpected = last.plusDays(interval),
            likelySubscription = exact && subscriptionInterval,
            estimatedMonthlyCost = Money(monthly),
        )
    }

    private fun median(values: List<Long>): Long {
        val s = values.sorted()
        return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
    }
}
