package ke.pesa.intelligence.core.analytics

import ke.pesa.intelligence.core.common.Money
import ke.pesa.intelligence.core.ledger.ReversalLinker
import ke.pesa.intelligence.core.model.Categories
import ke.pesa.intelligence.core.model.StoredTransaction
import ke.pesa.intelligence.core.model.TxSource
import java.time.LocalDate
import java.time.YearMonth

data class CategoryShare(val categoryId: String, val total: Money, val count: Int, val percent: Int)
data class RankedParty(val key: String, val label: String, val total: Money, val count: Int)
data class CategoryChange(val categoryId: String, val previous: Money, val current: Money) {
    val delta: Money get() = current - previous
}

object Breakdown {

    internal fun expenses(txs: List<StoredTransaction>, from: LocalDate?, to: LocalDate?): List<StoredTransaction> {
        val neutral = ReversalLinker.neutralisedIds(txs)
        return txs.filter {
            it.id !in neutral && flowOf(it) == Flow.EXPENSE &&
                (from == null || Analytics.localDate(it) >= from) &&
                (to == null || Analytics.localDate(it) <= to)
        }
    }

    /** Expenditure by category, largest first. Percentages are whole numbers of the total. */
    fun byCategory(txs: List<StoredTransaction>, from: LocalDate? = null, to: LocalDate? = null): List<CategoryShare> {
        val groups = expenses(txs, from, to).groupBy { it.categoryId ?: Categories.OTHER.id }
        val grand = groups.values.sumOf { g -> g.sumOf { it.amount.cents } }
        return groups.map { (id, g) ->
            val total = g.sumOf { it.amount.cents }
            CategoryShare(id, Money(total), g.size, if (grand == 0L) 0 else (total * 100 / grand).toInt())
        }.sortedByDescending { it.total.cents }
    }

    /** People you send money to, by total sent. Phone number is the identity when present. */
    fun topRecipients(txs: List<StoredTransaction>, limit: Int = 5, from: LocalDate? = null, to: LocalDate? = null): List<RankedParty> =
        expenses(txs, from, to)
            .filter { it.source == TxSource.SMS && isPersonToPersonSend(it) }
            .groupBy { it.counterpartyPhone ?: it.counterpartyName?.uppercase() ?: "?" }
            .map { (key, g) ->
                RankedParty(key, g.firstNotNullOfOrNull { it.counterpartyName } ?: key, Money(g.sumOf { it.amount.cents }), g.size)
            }
            .sortedByDescending { it.total.cents }.take(limit)

    /** Merchants and billers (till, buy goods, paybill) by total spent. */
    fun topMerchants(txs: List<StoredTransaction>, limit: Int = 5, from: LocalDate? = null, to: LocalDate? = null): List<RankedParty> =
        expenses(txs, from, to)
            .filter { it.merchantName != null }
            .groupBy { it.merchantName!!.uppercase() }
            .map { (key, g) -> RankedParty(key, g.first().merchantName!!, Money(g.sumOf { it.amount.cents }), g.size) }
            .sortedByDescending { it.total.cents }.take(limit)

    /** Most frequent payees (merchant or person) by number of transactions. */
    fun mostFrequent(txs: List<StoredTransaction>, limit: Int = 5): List<RankedParty> =
        expenses(txs, null, null)
            .groupBy { it.merchantName?.uppercase() ?: it.counterpartyPhone ?: it.counterpartyName?.uppercase() ?: "?" }
            .filterKeys { it != "?" }
            .map { (key, g) ->
                RankedParty(key, g.firstNotNullOfOrNull { it.merchantName ?: it.counterpartyName } ?: key, Money(g.sumOf { it.amount.cents }), g.size)
            }
            .sortedWith(compareByDescending<RankedParty> { it.count }.thenByDescending { it.total.cents })
            .take(limit)

    /** Per-category change between two months, biggest absolute change first. */
    fun compareMonths(txs: List<StoredTransaction>, current: YearMonth, previous: YearMonth): List<CategoryChange> {
        val cur = byCategory(txs, current.atDay(1), current.atEndOfMonth()).associate { it.categoryId to it.total }
        val prev = byCategory(txs, previous.atDay(1), previous.atEndOfMonth()).associate { it.categoryId to it.total }
        return (cur.keys + prev.keys).map { id ->
            CategoryChange(id, prev[id] ?: Money.ZERO, cur[id] ?: Money.ZERO)
        }.sortedByDescending { Math.abs(it.delta.cents) }
    }
}
