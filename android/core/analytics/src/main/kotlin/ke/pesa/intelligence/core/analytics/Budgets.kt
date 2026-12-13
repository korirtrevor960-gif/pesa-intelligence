package ke.pesa.intelligence.core.analytics

import ke.pesa.intelligence.core.common.Money
import ke.pesa.intelligence.core.model.StoredTransaction
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

enum class BudgetPeriod { WEEK, MONTH }
enum class BudgetStatus { OK, WARNING, EXCEEDED }

/** [categoryId] null means an overall budget across all categories. */
data class Budget(val id: String, val categoryId: String?, val period: BudgetPeriod, val limit: Money)

data class BudgetProgress(
    val budget: Budget,
    val spent: Money,
    val remaining: Money,
    val percentUsed: Int,
    val status: BudgetStatus,
    val windowStart: LocalDate,
    val windowEnd: LocalDate,
)

object Budgets {
    const val WARNING_PERCENT = 80

    fun window(period: BudgetPeriod, today: LocalDate): Pair<LocalDate, LocalDate> = when (period) {
        BudgetPeriod.WEEK -> {
            val start = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            start to start.plusDays(6)
        }
        BudgetPeriod.MONTH -> today.withDayOfMonth(1) to today.withDayOfMonth(today.lengthOfMonth())
    }

    fun progress(budget: Budget, txs: List<StoredTransaction>, today: LocalDate): BudgetProgress =
        progressFor(budget, txs, window(budget.period, today))

    /** Progress for a specific historical window (budget history). */
    fun progressFor(budget: Budget, txs: List<StoredTransaction>, window: Pair<LocalDate, LocalDate>): BudgetProgress {
        val (start, end) = window
        val spentCents = Breakdown.expenses(txs, start, end)
            .filter { budget.categoryId == null || (it.categoryId ?: "other") == budget.categoryId }
            .sumOf { it.amount.cents }
        val spent = Money(spentCents)
        val limit = budget.limit.cents
        val percent = if (limit <= 0) 0 else (spentCents * 100 / limit).toInt()
        val status = when {
            limit > 0 && spentCents > limit -> BudgetStatus.EXCEEDED
            percent >= WARNING_PERCENT -> BudgetStatus.WARNING
            else -> BudgetStatus.OK
        }
        return BudgetProgress(budget, spent, budget.limit - spent, percent, status, start, end)
    }

    /** The last [count] completed windows plus the current one, oldest first. */
    fun history(budget: Budget, txs: List<StoredTransaction>, today: LocalDate, count: Int = 6): List<BudgetProgress> =
        (count downTo 0).map { back ->
            val ref = when (budget.period) {
                BudgetPeriod.WEEK -> today.minusWeeks(back.toLong())
                BudgetPeriod.MONTH -> today.minusMonths(back.toLong())
            }
            progressFor(budget, txs, window(budget.period, ref))
        }
}

data class Contribution(val amount: Money, val at: Instant, val note: String? = null)

data class SavingsGoal(
    val id: String,
    val name: String,
    val target: Money,
    val startDate: LocalDate,
    val targetDate: LocalDate?,
    val contributions: List<Contribution>,
)

enum class GoalStatus { REACHED, ON_TRACK, BEHIND, OVERDUE, NO_TARGET_DATE }

data class GoalProgress(
    val saved: Money,
    val remaining: Money,
    val percent: Int,
    val requiredPerMonth: Money?,
    val daysLeft: Long?,
    val status: GoalStatus,
)

/** Savings are only what the user explicitly contributes. Received money is never counted. */
object Goals {
    fun progress(goal: SavingsGoal, today: LocalDate): GoalProgress {
        val saved = Money(goal.contributions.sumOf { it.amount.cents })
        val remainingCents = (goal.target.cents - saved.cents).coerceAtLeast(0)
        val percent = if (goal.target.cents <= 0) 0 else (saved.cents * 100 / goal.target.cents).toInt().coerceAtMost(100)
        val target = goal.targetDate
        if (remainingCents == 0L) return GoalProgress(saved, Money.ZERO, 100, Money.ZERO, target?.let { ChronoUnit.DAYS.between(today, it) }, GoalStatus.REACHED)
        if (target == null) return GoalProgress(saved, Money(remainingCents), percent, null, null, GoalStatus.NO_TARGET_DATE)
        val daysLeft = ChronoUnit.DAYS.between(today, target)
        if (daysLeft < 0) return GoalProgress(saved, Money(remainingCents), percent, null, daysLeft, GoalStatus.OVERDUE)
        val months = maxOf(1L, (daysLeft + 29) / 30)
        val perMonth = Money((remainingCents + months - 1) / months)
        val total = ChronoUnit.DAYS.between(goal.startDate, target).coerceAtLeast(1)
        val elapsed = ChronoUnit.DAYS.between(goal.startDate, today).coerceIn(0, total)
        val onTrack = saved.cents * total >= goal.target.cents * elapsed
        return GoalProgress(saved, Money(remainingCents), percent, perMonth, daysLeft, if (onTrack) GoalStatus.ON_TRACK else GoalStatus.BEHIND)
    }
}
