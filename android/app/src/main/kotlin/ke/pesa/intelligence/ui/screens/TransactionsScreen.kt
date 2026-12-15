@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package ke.pesa.intelligence.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ke.pesa.intelligence.core.common.Money
import ke.pesa.intelligence.core.common.PhoneMask
import ke.pesa.intelligence.core.model.Categories
import ke.pesa.intelligence.core.model.Direction
import ke.pesa.intelligence.core.model.StoredTransaction
import ke.pesa.intelligence.core.model.TxSource
import ke.pesa.intelligence.core.model.TxType
import ke.pesa.intelligence.data.db.SmsRecordEntity
import ke.pesa.intelligence.ui.AppViewModel
import ke.pesa.intelligence.ui.components.Avatar
import ke.pesa.intelligence.ui.components.Badge
import ke.pesa.intelligence.ui.components.categoryColor
import ke.pesa.intelligence.core.common.NairobiTime
import ke.pesa.intelligence.ui.components.EmptyState
import ke.pesa.intelligence.ui.components.LabelValue
import ke.pesa.intelligence.ui.components.Muted
import ke.pesa.intelligence.ui.components.Negative
import ke.pesa.intelligence.ui.components.Positive
import ke.pesa.intelligence.ui.components.ScreenPadding
import ke.pesa.intelligence.ui.components.Warning
import ke.pesa.intelligence.ui.components.formatDay
import ke.pesa.intelligence.ui.components.formatDayTime
import ke.pesa.intelligence.ui.components.humanize
import java.time.Instant

@Composable
fun TransactionRow(tx: StoredTransaction, reversed: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Avatar(titleOf(tx), categoryColor(tx.categoryId))
        Column(Modifier.weight(1f)) {
            Text(titleOf(tx), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 1)
            Muted("${humanize(tx.type.name)} · ${Categories.nameOf(tx.categoryId)}${if (tx.timeEstimated) " · time unknown" else ""}")
            if (reversed) Muted("Reversed: not counted in totals")
        }
        val sign = when (tx.direction) { Direction.IN -> "+"; Direction.OUT -> "-"; Direction.NEUTRAL -> "" }
        val color = when (tx.direction) { Direction.IN -> Positive; Direction.OUT -> Negative; Direction.NEUTRAL -> MaterialTheme.colorScheme.onSurface }
        Text("$sign${tx.amount.format()}", color = color, fontWeight = FontWeight.SemiBold)
    }
}

fun titleOf(tx: StoredTransaction): String =
    tx.merchantName ?: tx.counterpartyName ?: tx.counterpartyPhone?.let { PhoneMask.mask(it) } ?: humanize(tx.type.name)

@Composable
fun TransactionsScreen(vm: AppViewModel) {
    val txs by vm.transactions.collectAsState()
    val d by vm.derived.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    var typeFilter by rememberSaveable { mutableStateOf<String?>(null) }
    var categoryFilter by rememberSaveable { mutableStateOf<String?>(null) }
    var directionFilter by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var adding by rememberSaveable { mutableStateOf(false) }

    val filtered = remember(txs, query, typeFilter, categoryFilter, directionFilter) {
        val q = query.trim().lowercase()
        txs.filter { t ->
            (typeFilter == null || t.type.name == typeFilter) &&
                (categoryFilter == null || (t.categoryId ?: Categories.OTHER.id) == categoryFilter) &&
                (directionFilter == null || t.direction.name == directionFilter) &&
                (q.isEmpty() || listOfNotNull(t.reference, t.counterpartyName, t.counterpartyPhone, t.merchantName, t.accountRef, t.note, t.amount.toPlainString())
                    .any { it.lowercase().contains(q) })
        }
    }

    val grouped = remember(filtered) { filtered.groupBy { NairobiTime.toLocal(it.occurredAt).toLocalDate() } }

    LazyColumn(contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = query, onValueChange = { query = it }, modifier = Modifier.weight(1f), singleLine = true,
                        label = { Text("Search name, number, reference, amount") },
                    )
                    Button(onClick = { adding = true }) { Text("Add cash") }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = directionFilter == "IN", onClick = { directionFilter = if (directionFilter == "IN") null else "IN" }, label = { Text("Money in") })
                    FilterChip(selected = directionFilter == "OUT", onClick = { directionFilter = if (directionFilter == "OUT") null else "OUT" }, label = { Text("Money out") })
                    DropdownChip("Type", typeFilter?.let { humanize(it) }, TxType.entries.map { it.name to humanize(it.name) }) { typeFilter = it }
                    DropdownChip("Category", categoryFilter?.let { Categories.nameOf(it) }, Categories.ALL.map { it.id to it.name }) { categoryFilter = it }
                }
                Muted("${filtered.size} of ${txs.size} transactions")
            }
        }
        if (txs.isEmpty()) {
            item { EmptyState("No transactions yet", "Allow SMS access in Settings to record M-Pesa messages, or add a cash entry.") }
        } else if (filtered.isEmpty()) {
            item { EmptyState("Nothing matches", "Try a different search or clear the filters.") }
        }
        val today = d.today
        grouped.forEach { (date, list) ->
            item(key = "day-$date") {
                Text(
                    when (date) { today -> "Today"; today.minusDays(1) -> "Yesterday"; else -> date.format(java.time.format.DateTimeFormatter.ofPattern("EEE, d MMM yyyy", java.util.Locale.US)) },
                    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 12.dp, bottom = 2.dp),
                )
            }
            items(list, key = { it.id }) { tx ->
                TransactionRow(tx, reversed = tx.id in d.neutralised, onClick = { selectedId = tx.id })
            }
        }
    }

    txs.firstOrNull { it.id == selectedId }?.let { tx ->
        TransactionDetailDialog(vm, tx, reversed = tx.id in d.neutralised, onDismiss = { selectedId = null })
    }
    if (adding) AddCashDialog(vm, onDismiss = { adding = false })
}

@Composable
private fun DropdownChip(label: String, selected: String?, options: List<Pair<String, String>>, onSelect: (String?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        FilterChip(selected = selected != null, onClick = { open = true }, label = { Text(selected ?: label) })
        androidx.compose.material3.DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text("All") }, onClick = { onSelect(null); open = false })
            options.forEach { (id, name) -> DropdownMenuItem(text = { Text(name) }, onClick = { onSelect(id); open = false }) }
        }
    }
}

@Composable
private fun TransactionDetailDialog(vm: AppViewModel, tx: StoredTransaction, reversed: Boolean, onDismiss: () -> Unit) {
    var sms by remember(tx.id) { mutableStateOf<SmsRecordEntity?>(null) }
    val entities by vm.entities.collectAsState()
    val entity = entities.firstOrNull { it.id == tx.id }
    LaunchedEffect(tx.id, entity?.smsRecordId) { sms = vm.smsFor(entity?.smsRecordId) }
    var note by remember(tx.id) { mutableStateOf(tx.note.orEmpty()) }
    var rememberRule by remember(tx.id) { mutableStateOf(true) }
    var showSms by remember(tx.id) { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = { vm.setNote(tx.id, note); onDismiss() }) { Text("Save note and close") } },
        dismissButton = {
            Row {
                if (tx.source == TxSource.MANUAL) TextButton(onClick = { vm.deleteManual(tx.id); onDismiss() }) { Text("Delete") }
                TextButton(onClick = onDismiss) { Text("Close") }
            }
        },
        title = { Text(titleOf(tx)) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Badge(if (tx.source == TxSource.SMS) "From M-Pesa SMS" else "Manual entry", MaterialTheme.colorScheme.primary)
                    if (reversed) Badge("Reversed", Warning)
                    if (entity?.confidence == "LOW") Badge("Low confidence", Warning)
                }
                LabelValue("Amount", tx.amount.format())
                LabelValue("Type", humanize(tx.type.name))
                LabelValue("When", if (tx.timeEstimated) "${formatDay(tx.occurredAt)} (time not in message)" else formatDayTime(tx.occurredAt))
                tx.reference?.let { LabelValue("Reference", it) }
                tx.fee?.let { LabelValue("Fee", it.format()) }
                tx.counterpartyName?.let { LabelValue("Name", it) }
                tx.counterpartyPhone?.let { LabelValue("Phone", PhoneMask.mask(it)) }
                tx.merchantName?.let { LabelValue("Merchant", it) }
                tx.accountRef?.let { LabelValue("Account", it) }
                tx.originalReference?.let { LabelValue("Reverses", it) }
                tx.reportedBalance?.let { LabelValue("Balance after", it.format()) }
                tx.fulizaOutstanding?.let { LabelValue("Fuliza outstanding", it.format()) }

                Muted("Category")
                var catOpen by remember { mutableStateOf(false) }
                Box {
                    OutlinedButton(onClick = { catOpen = true }) { Text(Categories.nameOf(tx.categoryId)) }
                    androidx.compose.material3.DropdownMenu(expanded = catOpen, onDismissRequest = { catOpen = false }) {
                        Categories.ALL.forEach { c ->
                            DropdownMenuItem(text = { Text(c.name) }, onClick = { vm.setCategory(tx, c.id, rememberRule); catOpen = false })
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = rememberRule, onCheckedChange = { rememberRule = it })
                    Text("Remember this for the same merchant or person", style = MaterialTheme.typography.bodySmall)
                }
                OutlinedTextField(value = note, onValueChange = { note = it }, label = { Text("Note") }, modifier = Modifier.fillMaxWidth())

                if (sms != null) {
                    TextButton(onClick = { showSms = !showSms }) { Text(if (showSms) "Hide original SMS" else "Show original SMS") }
                    if (showSms) Text(sms!!.body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
    )
}

@Composable
private fun AddCashDialog(vm: AppViewModel, onDismiss: () -> Unit) {
    var amount by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var incoming by remember { mutableStateOf(false) }
    var categoryId by remember { mutableStateOf<String?>(null) }
    val parsed = Money.parse(amount)
    val valid = parsed != null && parsed.cents > 0
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add a cash entry") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Muted("Records money outside M-Pesa. It is dated now and does not change your M-Pesa balance.")
                OutlinedTextField(value = amount, onValueChange = { amount = it }, label = { Text("Amount (KES)") }, singleLine = true, isError = amount.isNotBlank() && !valid)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = !incoming, onClick = { incoming = false }, label = { Text("Spent") })
                    FilterChip(selected = incoming, onClick = { incoming = true }, label = { Text("Received") })
                }
                var open by remember { mutableStateOf(false) }
                Box {
                    OutlinedButton(onClick = { open = true }) { Text(categoryId?.let { Categories.nameOf(it) } ?: "Choose category") }
                    androidx.compose.material3.DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                        Categories.ALL.forEach { c -> DropdownMenuItem(text = { Text(c.name) }, onClick = { categoryId = c.id; open = false }) }
                    }
                }
                OutlinedTextField(value = note, onValueChange = { note = it }, label = { Text("Note (optional)") })
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = {
                vm.addManual(if (incoming) Direction.IN else Direction.OUT, parsed!!, categoryId, note, Instant.now())
                onDismiss()
            }) { Text("Add") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
