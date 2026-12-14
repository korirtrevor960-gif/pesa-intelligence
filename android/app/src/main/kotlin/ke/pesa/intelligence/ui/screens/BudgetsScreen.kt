package ke.pesa.intelligence.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import ke.pesa.intelligence.core.analytics.BudgetPeriod
import ke.pesa.intelligence.core.analytics.BudgetStatus
import ke.pesa.intelligence.core.analytics.GoalStatus
import ke.pesa.intelligence.core.common.Money
import ke.pesa.intelligence.core.model.Categories
import ke.pesa.intelligence.ui.AppViewModel
import ke.pesa.intelligence.ui.components.EmptyState
import ke.pesa.intelligence.ui.components.LabelValue
import ke.pesa.intelligence.ui.components.Muted
import ke.pesa.intelligence.ui.components.Negative
import ke.pesa.intelligence.ui.components.Positive
import ke.pesa.intelligence.ui.components.ProgressBar
import ke.pesa.intelligence.ui.components.ScreenPadding
import ke.pesa.intelligence.ui.components.SectionCard
import ke.pesa.intelligence.ui.components.SectionTitle
import ke.pesa.intelligence.ui.components.Warning
import ke.pesa.intelligence.ui.components.humanize
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BudgetsScreen(vm: AppViewModel) {
    val d by vm.derived.collectAsState()
    var addBudget by rememberSaveable { mutableStateOf(false) }
    var addGoal by rememberSaveable { mutableStateOf(false) }
    var contributeTo by rememberSaveable { mutableStateOf<String?>(null) }
    var historyFor by rememberSaveable { mutableStateOf<String?>(null) }

    LazyColumn(contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                SectionTitle("Budgets")
                Button(onClick = { addBudget = true }) { Text("New budget") }
            }
        }
        if (d.budgetProgress.isEmpty()) {
            item { EmptyState("No budgets yet", "Set a weekly or monthly limit for a category or for all spending. Progress is calculated from your real transactions.") }
        }
        items2(d.budgetProgress) { p ->
            SectionCard {
                val name = p.budget.categoryId?.let { Categories.nameOf(it) } ?: "All spending"
                Text("$name · ${if (p.budget.period == BudgetPeriod.WEEK) "weekly" else "monthly"}", style = MaterialTheme.typography.bodyLarge)
                val color = when (p.status) { BudgetStatus.OK -> Positive; BudgetStatus.WARNING -> Warning; BudgetStatus.EXCEEDED -> Negative }
                ProgressBar(p.percentUsed, color)
                LabelValue("Spent", "${p.spent.format()} of ${p.budget.limit.format()} (${p.percentUsed}%)", color)
                LabelValue(if (p.remaining.isNegative) "Over by" else "Remaining", Money(Math.abs(p.remaining.cents)).format())
                Muted("${p.windowStart} to ${p.windowEnd}")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { historyFor = if (historyFor == p.budget.id) null else p.budget.id }) { Text(if (historyFor == p.budget.id) "Hide history" else "History") }
                    TextButton(onClick = { vm.archiveBudget(p.budget.id) }) { Text("Remove") }
                }
                if (historyFor == p.budget.id) {
                    d.budgetHistory[p.budget.id].orEmpty().forEach { h ->
                        LabelValue("${h.windowStart}", "${h.spent.format()} (${h.percentUsed}%)")
                    }
                }
            }
        }

        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                SectionTitle("Savings goals")
                Button(onClick = { addGoal = true }) { Text("New goal") }
            }
        }
        if (d.goals.isEmpty()) {
            item { EmptyState("No goals yet", "Create a goal and record contributions as you set money aside. Contributions are your own entries; they do not move real money.") }
        }
        items2(d.goals) { (goal, p) ->
            SectionCard {
                Text(goal.name, style = MaterialTheme.typography.bodyLarge)
                ProgressBar(p.percent, if (p.status == GoalStatus.OVERDUE || p.status == GoalStatus.BEHIND) Warning else Positive)
                LabelValue("Saved", "${p.saved.format()} of ${goal.target.format()} (${p.percent}%)")
                LabelValue("Remaining", p.remaining.format())
                p.requiredPerMonth?.let { if (p.status != GoalStatus.REACHED) LabelValue("Needed per month", it.format()) }
                Muted(
                    when (p.status) {
                        GoalStatus.REACHED -> "Goal reached."
                        GoalStatus.ON_TRACK -> "On track${p.daysLeft?.let { " · $it days left" } ?: ""}"
                        GoalStatus.BEHIND -> "Behind schedule${p.daysLeft?.let { " · $it days left" } ?: ""}"
                        GoalStatus.OVERDUE -> "Target date has passed"
                        GoalStatus.NO_TARGET_DATE -> "No target date"
                    },
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { contributeTo = goal.id }) { Text("Add contribution") }
                    TextButton(onClick = { vm.archiveGoal(goal.id) }) { Text("Remove") }
                }
            }
        }
    }

    if (addBudget) BudgetDialog(vm, onDismiss = { addBudget = false })
    if (addGoal) GoalDialog(vm, onDismiss = { addGoal = false })
    contributeTo?.let { id -> ContributionDialog(vm, id, onDismiss = { contributeTo = null }) }
}

/** LazyColumn items for a plain list without needing keys. */
private fun <T> androidx.compose.foundation.lazy.LazyListScope.items2(list: List<T>, content: @Composable (T) -> Unit) {
    items(list.size) { i -> content(list[i]) }
}

@Composable
private fun BudgetDialog(vm: AppViewModel, onDismiss: () -> Unit) {
    var amount by remember { mutableStateOf("") }
    var category by remember { mutableStateOf<String?>(null) }
    var weekly by remember { mutableStateOf(false) }
    val parsed = Money.parse(amount)
    val valid = parsed != null && parsed.cents > 0
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New budget") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = amount, onValueChange = { amount = it }, label = { Text("Limit (KES)") }, singleLine = true, isError = amount.isNotBlank() && !valid)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = !weekly, onClick = { weekly = false }, label = { Text("Monthly") })
                    FilterChip(selected = weekly, onClick = { weekly = true }, label = { Text("Weekly") })
                }
                var open by remember { mutableStateOf(false) }
                Box {
                    OutlinedButton(onClick = { open = true }) { Text(category?.let { Categories.nameOf(it) } ?: "All spending") }
                    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                        DropdownMenuItem(text = { Text("All spending") }, onClick = { category = null; open = false })
                        Categories.ALL.forEach { c -> DropdownMenuItem(text = { Text(c.name) }, onClick = { category = c.id; open = false }) }
                    }
                }
            }
        },
        confirmButton = { TextButton(enabled = valid, onClick = { vm.saveBudget(null, category, if (weekly) BudgetPeriod.WEEK else BudgetPeriod.MONTH, parsed!!); onDismiss() }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun GoalDialog(vm: AppViewModel, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var amount by remember { mutableStateOf("") }
    var date by remember { mutableStateOf("") }
    val parsed = Money.parse(amount)
    val target = date.trim().takeIf { it.isNotEmpty() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    val dateOk = date.isBlank() || (target != null && target.isAfter(LocalDate.now()))
    val valid = name.isNotBlank() && parsed != null && parsed.cents > 0 && dateOk
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New savings goal") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Name") }, singleLine = true)
                OutlinedTextField(value = amount, onValueChange = { amount = it }, label = { Text("Target (KES)") }, singleLine = true, isError = amount.isNotBlank() && (parsed == null || parsed.cents <= 0))
                OutlinedTextField(value = date, onValueChange = { date = it }, label = { Text("Target date, optional (YYYY-MM-DD)") }, singleLine = true, isError = !dateOk)
            }
        },
        confirmButton = { TextButton(enabled = valid, onClick = { vm.saveGoal(name, parsed!!, target); onDismiss() }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun ContributionDialog(vm: AppViewModel, goalId: String, onDismiss: () -> Unit) {
    var amount by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    val parsed = Money.parse(amount)
    val valid = parsed != null && parsed.cents > 0
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add contribution") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = amount, onValueChange = { amount = it }, label = { Text("Amount (KES)") }, singleLine = true, isError = amount.isNotBlank() && !valid)
                OutlinedTextField(value = note, onValueChange = { note = it }, label = { Text("Note, optional") }, singleLine = true)
            }
        },
        confirmButton = { TextButton(enabled = valid, onClick = { vm.contribute(goalId, parsed!!, note); onDismiss() }) { Text("Add") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
