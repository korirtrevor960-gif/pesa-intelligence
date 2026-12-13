package ke.pesa.intelligence.core.analytics

import ke.pesa.intelligence.core.common.Money
import ke.pesa.intelligence.core.common.NairobiTime
import ke.pesa.intelligence.core.ledger.ReversalLinker
import ke.pesa.intelligence.core.model.StoredTransaction
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.TemporalAdjusters

data class Totals(
    val received: Money,
    val sent: Money,
    val expenditure: Money,
    val fees: Money,
    val cashWithdrawn: Money,
    val transactionCount: Int,
) {
    /** Income minus expenditure minus fees. */
    val netCashFlow: Money get() = received - expenditure - fees

    companion object {
        val EMPTY = Totals(Money.ZERO, Money.ZERO, Money.ZERO, Money.ZERO, Money.ZERO, 0)
    }
}

enum class Period { DAY, WEEK, MONTH, YEAR }

data class BucketSummary(val start: LocalDate, val totals: Totals)

object Analytics {

    /**
     * Totals over [txs]. Reversed transactions and their reversals cancel out and are left
     * out of income and expenditure; fees are still counted because they were really paid.
     * Pass the full history so reversals can find their originals.
     */
    fun totals(txs: List<StoredTransaction>, inRange: (StoredTransaction) -> Boolean = { true }): Totals {
        val neutral = ReversalLinker.neutralisedIds(txs)
        var received = Money.ZERO
        var sent = Money.ZERO
        var expenditure = Money.ZERO
        var fees = Money.ZERO
        var withdrawn = Money.ZERO
        var count = 0
        for (tx in txs) {
            if (!inRange(tx)) continue
            count++
            fees += tx.fee ?: Money.ZERO
            if (tx.id in neutral) continue
            when (flowOf(tx)) {
                Flow.INCOME -> received += tx.amount
                Flow.EXPENSE -> {
                    expenditure += tx.amount
                    if (isPersonToPersonSend(tx)) sent += tx.amount
                }
                Flow.TRANSFER_OUT ->
                    if (tx.type.name.endsWith("WITHDRAWAL")) withdrawn += tx.amount
                Flow.TRANSFER_IN -> Unit
            }
        }
        return Totals(received, sent, expenditure, fees, withdrawn, count)
    }

    fun totalsBetween(txs: List<StoredTransaction>, fromInclusive: LocalDate, toInclusive: LocalDate): Totals =
        totals(txs) { localDate(it) in fromInclusive..toInclusive }

    fun localDate(tx: StoredTransaction): LocalDate = NairobiTime.toLocal(tx.occurredAt).toLocalDate()

    fun bucketStart(date: LocalDate, period: Period): LocalDate = when (period) {
        Period.DAY -> date
        Period.WEEK -> date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        Period.MONTH -> date.withDayOfMonth(1)
        Period.YEAR -> date.withDayOfYear(1)
    }

    /** One summary per bucket that has at least one transaction, oldest first. */
    fun buckets(txs: List<StoredTransaction>, period: Period): List<BucketSummary> =
        txs.groupBy { bucketStart(localDate(it), period) }
            .toSortedMap()
            .map { (start, _) ->
                BucketSummary(start, totals(txs) { bucketStart(localDate(it), period) == start })
            }

    fun averageDailyExpenditure(txs: List<StoredTransaction>, from: LocalDate, to: LocalDate): Money {
        val days = java.time.temporal.ChronoUnit.DAYS.between(from, to) + 1
        if (days <= 0) return Money.ZERO
        return Money(totalsBetween(txs, from, to).expenditure.cents / days)
    }

    fun averageTransactionValue(txs: List<StoredTransaction>, from: LocalDate, to: LocalDate): Money {
        val neutral = ReversalLinker.neutralisedIds(txs)
        val inRange = txs.filter { localDate(it) in from..to && it.id !in neutral && flowOf(it) in setOf(Flow.INCOME, Flow.EXPENSE) }
        if (inRange.isEmpty()) return Money.ZERO
        return Money(inRange.sumOf { it.amount.cents } / inRange.size)
    }

    fun month(txs: List<StoredTransaction>, ym: YearMonth): Totals =
        totalsBetween(txs, ym.atDay(1), ym.atEndOfMonth())

    fun instantRange(from: LocalDate, toInclusive: LocalDate): Pair<Instant, Instant> =
        NairobiTime.startOfDay(from) to NairobiTime.startOfDay(toInclusive.plusDays(1))
}
