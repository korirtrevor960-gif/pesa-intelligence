package ke.pesa.intelligence.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ke.pesa.intelligence.core.analytics.InsightLevel
import ke.pesa.intelligence.core.ledger.BalanceBasis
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
import ke.pesa.intelligence.core.model.Categories
import java.time.format.TextStyle
import java.util.Locale

@Composable
fun HomeScreen(vm: AppViewModel, onOpenSettings: () -> Unit) {
    val d by vm.derived.collectAsState()
    val txs by vm.transactions.collectAsState()
    val smsCounts by vm.smsCounts.collectAsState()

    if (!d.ready) {
        EmptyState("Loading", "Reading your transactions.")
        return
    }
    if (txs.isEmpty()) {
        Column(Modifier.fillMaxWidth()) {
            EmptyState(
                "No transactions yet",
                "Nothing has been recorded. Once SMS access is allowed in Settings, new M-Pesa messages appear here automatically. " +
                    "You can also import the M-Pesa messages already on this phone from Settings, or add a cash entry in Transactions.",
            )
            val waiting = smsCounts.firstOrNull { it.status == "RECEIVED" }?.count ?: 0
            if (waiting > 0) Muted("$waiting message(s) are stored and waiting to be processed.", Modifier.padding(horizontal = 24.dp))
        }
        return
    }

    LazyColumn(contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            SectionCard {
                val b = d.balance
                if (b == null) {
                    Muted("Balance")
                    Text("Not available", style = MaterialTheme.typography.headlineSmall)
                } else {
                    val confirmed = b.confirmed
                    Muted(if (b.basis == BalanceBasis.CONFIRMED_LATEST) "M-Pesa balance (from your latest SMS)" else "Estimated M-Pesa balance")
                    Text(b.estimated.format(), fontSize = 34.sp, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        when (b.basis) {
                            BalanceBasis.CONFIRMED_LATEST -> Badge("Confirmed by M-Pesa", Positive)
                            BalanceBasis.RECONSTRUCTED_FROM_ANCHOR -> Badge("Estimated after last SMS balance", Warning)
                            BalanceBasis.RECONSTRUCTED_FROM_OPENING -> Badge("Estimated: no SMS balance seen", Warning)
                        }
                        if (b.gaps.isNotEmpty()) Badge("${b.gaps.size} gap(s)", Negative)
                    }
                    if (confirmed != null && b.basis != BalanceBasis.CONFIRMED_LATEST) Muted("Last confirmed by M-Pesa: ${confirmed.format()}")
                    if (b.gaps.isNotEmpty()) {
                        Muted("Some balances reported by M-Pesa do not match the transactions in between, so messages may be missing from this phone. The estimate may be off.")
                    }
                }
                d.fulizaOutstanding?.let { LabelValue("Fuliza outstanding (estimated)", it.format()) }
            }
        }
        item {
            SectionCard {
                SectionTitle("This month")
                LabelValue("Money received", d.month.received.format(), Positive)
                LabelValue("Spending", d.month.expenditure.format(), Negative)
                LabelValue("Fees paid", d.month.fees.format())
                LabelValue("Net cash flow", d.month.netCashFlow.format(), if (d.month.netCashFlow.isNegative) Negative else Positive)
                Muted("Your own movements (withdrawals, Fuliza, reversals) are not counted as income or spending.")
            }
        }
        item {
            SectionCard {
                SectionTitle("Last 14 days")
                GroupedBarChart(
                    groups = d.last14Days.map { BarGroup(it.start.dayOfMonth.toString(), listOf(it.totals.received.cents, it.totals.expenditure.cents)) },
                    colors = listOf(Positive, Negative),
                    labelEvery = 2,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Badge("Received", Positive)
                    Badge("Spent", Negative)
                }
            }
        }
        item {
            SectionCard {
                SectionTitle("Where it went this month")
                ShareBars(d.monthCategories.take(6).map { Triple(Categories.nameOf(it.categoryId), it.total.format(), it.percent) })
            }
        }
        if (d.insights.isNotEmpty()) {
            item {
                SectionCard {
                    SectionTitle("Insights")
                    d.insights.forEach {
                        Text(it.text, style = MaterialTheme.typography.bodyMedium, color = if (it.level == InsightLevel.WARNING) Warning else MaterialTheme.colorScheme.onSurface)
                    }
                }
            }
        }
        item { SectionTitle("Recent transactions") }
        items(txs.take(6), key = { it.id }) { tx ->
            TransactionRow(tx, reversed = tx.id in d.neutralised, onClick = {})
        }
        item { Muted("Open the Transactions tab to see everything, search and edit categories.") }
    }
}
