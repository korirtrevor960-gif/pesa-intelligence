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
import ke.pesa.intelligence.ui.components.StatTile
import ke.pesa.intelligence.ui.theme.HeroBrush
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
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
            Column(Modifier.padding(horizontal = 4.dp)) {
                Text("Habari", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Muted(java.time.format.DateTimeFormatter.ofPattern("EEEE, d MMMM", java.util.Locale.US).format(d.today))
            }
        }
        item {
            val b = d.balance
            Column(
                Modifier.fillMaxWidth().background(HeroBrush, RoundedCornerShape(28.dp)).padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (b == null) {
                    Text("Balance", color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.labelLarge)
                    Text("Not available", color = Color.White, style = MaterialTheme.typography.headlineSmall)
                } else {
                    Text(
                        if (b.basis == BalanceBasis.CONFIRMED_LATEST) "M-Pesa balance" else "Estimated M-Pesa balance",
                        color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.labelLarge,
                    )
                    Text(b.estimated.format(), color = Color.White, fontSize = 38.sp, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        when (b.basis) {
                            BalanceBasis.CONFIRMED_LATEST -> Badge("Confirmed by M-Pesa", Color.White)
                            BalanceBasis.RECONSTRUCTED_FROM_ANCHOR -> Badge("Estimated after last SMS balance", Warning)
                            BalanceBasis.RECONSTRUCTED_FROM_OPENING -> Badge("Estimated: no SMS balance seen", Warning)
                        }
                        if (b.gaps.isNotEmpty()) Badge("${b.gaps.size} gap(s)", Color(0xFFFFB4B4))
                    }
                    val confirmed = b.confirmed
                    if (confirmed != null && b.basis != BalanceBasis.CONFIRMED_LATEST) {
                        Text("Last confirmed by M-Pesa: ${confirmed.format()}", color = Color.White.copy(alpha = 0.75f), style = MaterialTheme.typography.bodySmall)
                    }
                    if (b.gaps.isNotEmpty()) {
                        Text(
                            "Some balances reported by M-Pesa do not match the transactions in between, so messages may be missing from this phone. The estimate may be off.",
                            color = Color.White.copy(alpha = 0.75f), style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                d.fulizaOutstanding?.let { Text("Fuliza outstanding (estimated): ${it.format()}", color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.bodySmall) }
            }
        }
        item {
            val last = (androidx.compose.ui.platform.LocalContext.current.applicationContext as ke.pesa.intelligence.PesaApplication).container.settings.lastCatchUpAt
            Muted(if (last == 0L) "Automatic check-up: not run yet. Turn it on in Settings." else "Messages checked: " + ke.pesa.intelligence.ui.components.formatDayTime(last), Modifier.padding(horizontal = 4.dp))
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StatTile("Received this month", d.month.received.format(), Positive, Modifier.weight(1f))
                StatTile("Spent this month", d.month.expenditure.format(), Negative, Modifier.weight(1f))
            }
        }
        item {
            SectionCard {
                SectionTitle("This month in detail")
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
