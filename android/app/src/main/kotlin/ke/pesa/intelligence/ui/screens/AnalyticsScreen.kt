package ke.pesa.intelligence.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import ke.pesa.intelligence.core.analytics.Analytics
import ke.pesa.intelligence.core.analytics.RankedParty
import ke.pesa.intelligence.core.common.Money
import ke.pesa.intelligence.core.model.Categories
import ke.pesa.intelligence.ui.AppViewModel
import ke.pesa.intelligence.ui.components.Badge
import ke.pesa.intelligence.ui.components.BarGroup
import ke.pesa.intelligence.ui.components.EmptyState
import ke.pesa.intelligence.ui.components.GroupedBarChart
import ke.pesa.intelligence.ui.components.LabelValue
import ke.pesa.intelligence.ui.components.Muted
import ke.pesa.intelligence.ui.components.Negative
import ke.pesa.intelligence.ui.components.Positive
import ke.pesa.intelligence.ui.components.ScreenPadding
import ke.pesa.intelligence.ui.components.SectionCard
import ke.pesa.intelligence.ui.components.SectionTitle
import ke.pesa.intelligence.ui.components.ShareBars
import ke.pesa.intelligence.ui.components.Warning
import ke.pesa.intelligence.ui.components.humanize
import java.time.format.TextStyle
import java.util.Locale

@Composable
fun AnalyticsScreen(vm: AppViewModel) {
    val d by vm.derived.collectAsState()
    val txs by vm.transactions.collectAsState()
    if (!d.ready) { EmptyState("Loading", "Reading your transactions."); return }
    if (txs.isEmpty()) {
        EmptyState("Nothing to analyse yet", "Charts and trends appear once transactions have been recorded.")
        return
    }
    LazyColumn(contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            SectionCard {
                SectionTitle("Last 6 months")
                GroupedBarChart(
                    groups = d.last6Months.map { BarGroup(it.start.month.getDisplayName(TextStyle.SHORT, Locale.US), listOf(it.totals.received.cents, it.totals.expenditure.cents)) },
                    colors = listOf(Positive, Negative),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { Badge("Received", Positive); Badge("Spent", Negative) }
                val avg = Analytics.averageDailyExpenditure(txs, d.today.withDayOfMonth(1), d.today)
                LabelValue("Average daily spending this month", avg.format())
                val tx = Analytics.averageTransactionValue(txs, d.today.withDayOfMonth(1), d.today)
                LabelValue("Average transaction this month", tx.format())
            }
        }
        item {
            SectionCard {
                SectionTitle("This month vs last month")
                val cur = d.month; val prev = d.previousMonth
                CompareRow("Received", cur.received, prev.received, higherIsGood = true)
                CompareRow("Spending", cur.expenditure, prev.expenditure, higherIsGood = false)
                CompareRow("Fees", cur.fees, prev.fees, higherIsGood = false)
                if (d.categoryChanges.isNotEmpty()) {
                    Muted("By category")
                    d.categoryChanges.take(6).forEach {
                        val delta = it.delta
                        LabelValue(Categories.nameOf(it.categoryId), (if (delta.cents >= 0) "+" else "") + delta.format(), if (delta.cents > 0) Negative else Positive)
                    }
                }
            }
        }
        item {
            SectionCard {
                SectionTitle("Spending by category (this month)")
                ShareBars(d.monthCategories.map { Triple(Categories.nameOf(it.categoryId), it.total.format(), it.percent) })
            }
        }
        item { PartyCard("Top merchants this month", d.topMerchants) }
        item { PartyCard("Top recipients this month", d.topRecipients) }
        item { PartyCard("Most frequent payees (all time)", d.mostFrequent) }
        item {
            SectionCard {
                SectionTitle("Recurring payments")
                if (d.recurring.isEmpty()) {
                    Muted("None detected. A payment needs at least three regular, similar payments to the same payee.")
                } else {
                    Muted("Detected from your history. Confirm the ones that are real; dismiss the rest.")
                    d.recurring.forEach { r ->
                        SectionCard {
                            Text(r.label, style = MaterialTheme.typography.bodyLarge)
                            Muted("About ${r.typicalAmount.format()} every ${r.intervalDays} days · seen ${r.occurrences} times · next expected ${r.nextExpected}")
                            if (r.likelySubscription) Badge("Looks like a subscription", Warning)
                            Muted("About ${r.estimatedMonthlyCost.format()} per month")
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { vm.decideRecurring(r, true) }) { Text("Confirm") }
                                TextButton(onClick = { vm.decideRecurring(r, false) }) { Text("Not recurring") }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CompareRow(label: String, current: Money, previous: Money, higherIsGood: Boolean) {
    val delta = current - previous
    val good = if (higherIsGood) delta.cents >= 0 else delta.cents <= 0
    LabelValue(label, "${current.format()}  (${if (delta.cents >= 0) "+" else ""}${delta.format()})", if (delta.cents == 0L) androidx.compose.ui.graphics.Color.Unspecified else if (good) Positive else Negative)
}

@Composable
private fun PartyCard(title: String, parties: List<RankedParty>) {
    SectionCard {
        SectionTitle(title)
        if (parties.isEmpty()) Muted("Nothing to show yet.")
        parties.forEach { p ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(p.label, Modifier.weight(1f).padding(end = 8.dp), maxLines = 1, style = MaterialTheme.typography.bodyMedium)
                Text("${p.total.format()} · ${p.count}x", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
