package ke.pesa.intelligence.core.analytics

import ke.pesa.intelligence.core.common.Money
import ke.pesa.intelligence.core.model.Categories
import ke.pesa.intelligence.core.model.StoredTransaction
import java.time.LocalDate
import java.time.YearMonth

enum class InsightLevel { INFO, WARNING }
data class Insight(val id: String, val text: String, val level: InsightLevel)

/** Deterministic, explainable insights. No online service is involved. */
object Insights {
    private const val MIN_CHANGE_PERCENT = 20
    private val MIN_CHANGE = Money(500_00)

    fun generate(txs: List<StoredTransaction>, budgets: List<Budget>, today: LocalDate, limit: Int = 6): List<Insight> {
        val out = mutableListOf<Insight>()
        val ym = YearMonth.from(today)
        val prev = ym.minusMonths(1)

        // Budgets first: they are the most actionable.
        budgets.map { Budgets.progress(it, txs, today) }
            .filter { it.status != BudgetStatus.OK }
            .sortedByDescending { it.percentUsed }
            .forEach { p ->
                val what = p.budget.categoryId?.let { Categories.nameOf(it).lowercase() } ?: "overall"
                val period = if (p.budget.period == BudgetPeriod.WEEK) "weekly" else "monthly"
                out += if (p.status == BudgetStatus.EXCEEDED) {
                    Insight("budget-over-${p.budget.id}", "You have exceeded your $period $what budget by ${(-p.remaining).format()}.", InsightLevel.WARNING)
                } else {
                    Insight("budget-near-${p.budget.id}", "You have used ${p.percentUsed}% of your $period $what budget.", InsightLevel.WARNING)
                }
            }

        val thisMonth = Breakdown.byCategory(txs, ym.atDay(1), ym.atEndOfMonth())
        thisMonth.firstOrNull()?.let {
            out += Insight("top-category", "Your largest expense category this month is ${Categories.nameOf(it.categoryId).lowercase()} (${it.percent}% of spending).", InsightLevel.INFO)
        }

        Breakdown.compareMonths(txs, ym, prev)
            .filter { it.previous.cents > 0 && it.delta.cents >= MIN_CHANGE.cents && it.delta.cents * 100 >= it.previous.cents * MIN_CHANGE_PERCENT }
            .take(2)
            .forEach {
                val pct = it.delta.cents * 100 / it.previous.cents
                out += Insight("increase-${it.categoryId}", "Your ${Categories.nameOf(it.categoryId).lowercase()} expenses increased compared with last month (up ${it.delta.format()}, +$pct%).", InsightLevel.INFO)
            }

        val daysSoFar = today.dayOfMonth.toLong()
        val thisAvg = Analytics.totalsBetween(txs, ym.atDay(1), today).expenditure.cents / daysSoFar
        val prevAvg = Analytics.totalsBetween(txs, prev.atDay(1), prev.atEndOfMonth()).expenditure.cents / prev.lengthOfMonth()
        if (prevAvg > 0 && thisAvg > 0 && Math.abs(thisAvg - prevAvg) * 100 >= prevAvg * MIN_CHANGE_PERCENT) {
            val dir = if (thisAvg > prevAvg) "up" else "down"
            out += Insight("avg-daily", "Your average daily spending is ${Money(thisAvg).format()}, $dir from ${Money(prevAvg).format()} last month.", InsightLevel.INFO)
        }

        val recurring = Recurring.detect(txs)
        if (recurring.isNotEmpty()) {
            val monthly = Money(recurring.sumOf { it.estimatedMonthlyCost.cents })
            out += Insight("recurring", "${recurring.size} payment${if (recurring.size == 1) "" else "s"} appear to be recurring, costing about ${monthly.format()} a month.", InsightLevel.INFO)
        }
        return out.take(limit)
    }
}
