@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package ke.pesa.intelligence.ui.screens

import android.Manifest
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings as AndroidSettings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import ke.pesa.intelligence.PesaApplication
import ke.pesa.intelligence.core.common.Money
import ke.pesa.intelligence.core.model.TxType
import ke.pesa.intelligence.core.webhook.AuthType
import ke.pesa.intelligence.core.webhook.PayloadFormat
import ke.pesa.intelligence.core.webhook.UrlPolicy
import ke.pesa.intelligence.core.webhook.WebhookConfig
import ke.pesa.intelligence.sms.SmsPermission
import ke.pesa.intelligence.ui.AppViewModel
import ke.pesa.intelligence.ui.WebhookRow
import ke.pesa.intelligence.ui.components.Badge
import ke.pesa.intelligence.ui.components.LabelValue
import ke.pesa.intelligence.ui.components.Muted
import ke.pesa.intelligence.ui.components.Negative
import ke.pesa.intelligence.ui.components.Positive
import ke.pesa.intelligence.ui.components.ScreenPadding
import ke.pesa.intelligence.ui.components.SectionCard
import ke.pesa.intelligence.ui.components.SectionTitle
import ke.pesa.intelligence.ui.components.Warning
import ke.pesa.intelligence.ui.components.formatDayTime
import ke.pesa.intelligence.ui.components.humanize
import kotlinx.coroutines.launch
import java.util.UUID

@Composable
fun SettingsScreen(vm: AppViewModel) {
    val context = LocalContext.current
    val container = (context.applicationContext as PesaApplication).container
    val scope = rememberCoroutineScope()
    var tick by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { tick++ }
    val canReceive = remember(tick) { SmsPermission.canReceive(context) }
    val canRead = remember(tick) { SmsPermission.canReadHistory(context) }
    var message by remember { mutableStateOf<String?>(null) }
    var importing by remember { mutableStateOf(false) }

    val receiveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { tick++ }
    val readLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        tick++
        if (granted) {
            importing = true
            scope.launch {
                val n = runCatching { vm.importHistory() }
                message = n.fold({ "Imported $it new message(s)." }, { "Import failed: ${it.javaClass.simpleName}" })
                importing = false
            }
        } else message = "Reading existing messages was not allowed, so nothing was imported."
    }

    val smsCounts by vm.smsCounts.collectAsState()
    val unparsed by vm.unparsed.collectAsState()
    val webhooks by vm.webhooks.collectAsState()
    val outbox by vm.outboxCounts.collectAsState()
    val rules by vm.rules.collectAsState()
    val account by vm.account.collectAsState()
    var editing by remember { mutableStateOf<WebhookRow?>(null) }
    var creating by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var lockOn by remember(tick) { mutableStateOf(container.settings.appLockEnabled) }

    LazyColumn(contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        message?.let { m -> item { SectionCard { Text(m); TextButton(onClick = { message = null }) { Text("Dismiss") } } } }

        item {
            SectionCard {
                SectionTitle("SMS access")
                if (canReceive) Badge("Receiving M-Pesa messages", Positive) else Badge("Not allowed: nothing is being recorded", Negative)
                Muted("The app reads only messages from the sender MPESA, on this phone, to record your transactions. Messages are never forwarded anywhere unless you set up a webhook below.")
                if (!canReceive) {
                    Button(onClick = { receiveLauncher.launch(Manifest.permission.RECEIVE_SMS) }) { Text("Allow SMS access") }
                    if (SmsPermission.mayNeedRestrictedSettingsStep) {
                        Muted(
                            "Android 13 and newer block this permission for apps installed outside the Play Store. If the button does nothing: open App info, " +
                                "tap the three-dot menu, choose \"Allow restricted settings\", then come back and tap Allow again.",
                        )
                    }
                    OutlinedButton(onClick = { context.startActivity(appInfoIntent(context)) }) { Text("Open App info") }
                }
                val counts = smsCounts.associate { it.status to it.count }
                LabelValue("Messages stored", counts.values.sum().toString())
                LabelValue("Understood", (counts["PARSED"] ?: 0).toString())
                LabelValue("Not understood (kept for review)", (counts["UNPARSED"] ?: 0).toString())
                LabelValue("Duplicates ignored", (counts["DUPLICATE"] ?: 0).toString())
                Muted("Automatic check-up")
                if (canRead) {
                    val last = container.settings.lastCatchUpAt
                    Text(
                        if (last == 0L) "Runs when you open the app and every few hours. It finds M-Pesa messages the phone received while the app was not running."
                        else "Last check: ${formatDayTime(last)}. Found ${container.settings.lastCatchUpAdded} missed message(s).",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    OutlinedButton(onClick = {
                        scope.launch {
                            val n = container.catchUp.run()
                            tick++
                            message = if (n == null) "The check could not run." else if (n == 0) "Up to date: no missed messages." else "Found and added $n missed message(s)."
                        }
                    }) { Text("Check now") }
                } else {
                    Text("Turn this on so the app can find M-Pesa messages it missed, which keeps your balance and totals accurate. It only reads messages from MPESA.", style = MaterialTheme.typography.bodyMedium)
                    Button(onClick = { readLauncher.launch(Manifest.permission.READ_SMS) }) { Text("Turn on automatic check-up") }
                }
                Muted("To avoid missing messages, allow the app to run in the background: open battery settings and set Pesa Intelligence to Unrestricted or Not optimised.")
                OutlinedButton(onClick = { context.startActivity(Intent(AndroidSettings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }) { Text("Open battery settings") }
            }
        }

        item {
            SectionCard {
                SectionTitle("Import existing messages")
                Muted("Optional. Reads the M-Pesa messages already on this phone once, to build your history. Needs one extra permission, asked only now.")
                Button(enabled = !importing, onClick = {
                    if (canRead) {
                        importing = true
                        scope.launch {
                            val r = runCatching { vm.importHistory() }
                            message = r.fold({ "Imported $it new message(s)." }, { "Import failed: ${it.javaClass.simpleName}" })
                            importing = false
                        }
                    } else readLauncher.launch(Manifest.permission.READ_SMS)
                }) { Text(if (importing) "Importing..." else "Import M-Pesa messages") }
            }
        }

        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                SectionTitle("Webhooks")
                Button(onClick = { creating = true }) { Text("Add webhook") }
            }
            Muted("Send each new transaction to your own URL as JSON. Transactions are saved first, so a failing endpoint never loses data; failed sends are retried automatically.")
        }
        if (webhooks.isEmpty()) item { Muted("No webhooks configured.") }
        items(webhooks, key = { it.entity.id }) { row -> WebhookCard(vm, row, onEdit = { editing = row }) }
        if (outbox.isNotEmpty()) {
            item { Muted("Delivery queue: " + outbox.joinToString(", ") { "${humanize(it.status)} ${it.count}" }) }
        }

        item {
            SectionCard {
                SectionTitle("Balance tools")
                var opening by remember(account) { mutableStateOf(account?.let { Money(it.openingBalanceCents).toPlainString() } ?: "") }
                Muted("If your history starts after you began using M-Pesa, enter the balance you had just before your first recorded message. Leave empty when unsure.")
                OutlinedTextField(value = opening, onValueChange = { opening = it }, label = { Text("Opening balance (KES)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedButton(enabled = Money.parse(opening) != null, onClick = { vm.setOpeningBalance(Money.parse(opening)!!); message = "Opening balance saved." }) { Text("Save opening balance") }
                var statement by remember { mutableStateOf("") }
                var result by remember { mutableStateOf<String?>(null) }
                OutlinedTextField(value = statement, onValueChange = { statement = it }, label = { Text("Balance from your M-Pesa statement or *334#") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedButton(enabled = Money.parse(statement) != null, onClick = { result = vm.reconcile(Money.parse(statement)!!) }) { Text("Compare with app balance") }
                result?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            }
        }

        item {
            SectionCard {
                SectionTitle("Messages the app could not read")
                if (unparsed.isEmpty()) Muted("None. Every M-Pesa message was understood.")
                else Muted("These are kept, never deleted. After an app update that improves reading, tap Try again.")
                unparsed.take(20).forEach { r ->
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Muted(formatDayTime(r.receivedAt) + (r.error?.let { " · $it" } ?: ""))
                        Text(r.body, style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = { vm.reprocess(r.id) }) { Text("Try again") }
                    }
                }
            }
        }

        item {
            SectionCard {
                SectionTitle("Learned categories")
                if (rules.isEmpty()) Muted("When you change a category and choose to remember it, the rule appears here.")
                rules.forEach { r ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text("${r.pattern} -> ${ke.pesa.intelligence.core.model.Categories.nameOf(r.categoryId)}", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        TextButton(onClick = { vm.deleteRule(r.id) }) { Text("Remove") }
                    }
                }
            }
        }

        item { BackendCard(vm) { message = it } }
        item { DataCard(vm) { message = it } }

        item {
            SectionCard {
                SectionTitle("Privacy and security")
                val keyguard = context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Require phone unlock to open the app")
                        Muted(if (keyguard.isDeviceSecure) "Uses your screen lock (PIN, pattern, password or fingerprint)." else "Set a screen lock on this phone first.")
                    }
                    Switch(checked = lockOn, enabled = keyguard.isDeviceSecure || lockOn, onCheckedChange = { container.settings.appLockEnabled = it; lockOn = it })
                }
                Muted("Data stays on this phone. The app has no ads and no analytics. M-Pesa PINs are never read or stored. Android backups of app data are turned off.")
                OutlinedButton(onClick = { confirmDelete = true }) { Text("Delete all app data") }
            }
        }
        item { Muted("Pesa Intelligence 0.1.0 · parser ${container.parser.version}") }
    }

    if (creating) WebhookDialog(vm, null, onDismiss = { creating = false })
    editing?.let { row -> WebhookDialog(vm, row, onDismiss = { editing = null }) }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete all app data?") },
            text = { Text("This removes every stored message, transaction, budget, goal, webhook and setting from this phone. It cannot be undone. Your real M-Pesa account is not affected.") },
            confirmButton = { TextButton(onClick = { vm.deleteAllData(); confirmDelete = false; message = "All app data deleted." }) { Text("Delete everything") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

private fun appInfoIntent(context: Context): Intent =
    Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))

@Composable
private fun WebhookCard(vm: AppViewModel, row: WebhookRow, onEdit: () -> Unit) {
    val e = row.entity
    val lastOk by vm.deliveryLog(e.id).collectAsState(initial = emptyList())
    val queue by vm.outboxFor(e.id).collectAsState(initial = emptyList())
    var testResult by remember { mutableStateOf<String?>(null) }
    var showHistory by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val dead = queue.count { it.status == "DEAD" }
    val pending = queue.count { it.status == "PENDING" }
    SectionCard {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(e.name, style = MaterialTheme.typography.bodyLarge)
                Muted(UrlPolicy.redact(e.url))
            }
            Switch(checked = e.enabled, onCheckedChange = { vm.saveWebhook(row.config.copy(enabled = it)) })
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (row.config.includeRawMessage) Badge("Sends raw SMS", Warning)
            if (row.config.sendFullPhoneNumbers) Badge("Full numbers", Warning)
            if (pending > 0) Badge("$pending waiting", Warning)
            if (dead > 0) Badge("$dead failed for good", Negative)
        }
        lastOk.firstOrNull { it.failureClass == "NONE" }?.let { Muted("Last success: " + formatDayTime(it.at)) }
        lastOk.firstOrNull { it.failureClass != "NONE" }?.let { Muted("Last failure: " + formatDayTime(it.at) + " (" + humanize(it.failureClass) + ")") }
        testResult?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = { scope.launch { testResult = "Testing..."; testResult = vm.testWebhook(row.config).message } }) { Text("Test") }
            TextButton(onClick = onEdit) { Text("Edit") }
            TextButton(onClick = { showHistory = !showHistory }) { Text(if (showHistory) "Hide log" else "Log") }
            if (dead > 0) TextButton(onClick = { vm.retryDead(e.id) }) { Text("Retry failed") }
            TextButton(onClick = { vm.deleteWebhook(e.id) }) { Text("Delete") }
        }
        if (showHistory) {
            if (lastOk.isEmpty()) Muted("No delivery attempts yet.")
            lastOk.take(15).forEach {
                Muted("${formatDayTime(it.at)} · attempt ${it.attempt} · ${it.httpStatus?.let { s -> "HTTP $s" } ?: humanize(it.failureClass)} · ${it.durationMs} ms")
            }
        }
    }
}

@Composable
private fun WebhookDialog(vm: AppViewModel, row: WebhookRow?, onDismiss: () -> Unit) {
    val existing = row?.config
    var name by remember { mutableStateOf(existing?.name ?: "") }
    var url by remember { mutableStateOf(existing?.url ?: "") }
    var authType by remember { mutableStateOf(existing?.authType ?: AuthType.NONE) }
    var token by remember { mutableStateOf("") }
    var headerName by remember { mutableStateOf(existing?.authHeaderName ?: "") }
    var secret by remember { mutableStateOf("") }
    var headersText by remember { mutableStateOf(existing?.customHeaders?.keys?.joinToString("\n") { "$it: (saved)" } ?: "") }
    var format by remember { mutableStateOf(existing?.payloadFormat ?: PayloadFormat.STANDARD) }
    var template by remember { mutableStateOf(existing?.template ?: "") }
    var types by remember { mutableStateOf(existing?.types ?: emptySet()) }
    var raw by remember { mutableStateOf(existing?.includeRawMessage ?: false) }
    var fullPhones by remember { mutableStateOf(existing?.sendFullPhoneNumbers ?: false) }
    var insecure by remember { mutableStateOf(existing?.allowInsecureLocalHttp ?: false) }
    var testMsg by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    val urlCheck = if (url.isBlank()) null else UrlPolicy.validate(url, insecure)
    val urlError = (urlCheck as? UrlPolicy.Result.Rejected)?.reason
    val valid = name.isNotBlank() && url.isNotBlank() && urlError == null &&
        (format != PayloadFormat.TEMPLATE || template.isNotBlank()) &&
        (authType != AuthType.CUSTOM_HEADER || headerName.isNotBlank())

    fun build(): WebhookConfig {
        val keptHeaders = existing?.customHeaders.orEmpty()
        val parsed = headersText.lines().mapNotNull { line ->
            val i = line.indexOf(':')
            if (i <= 0) return@mapNotNull null
            val k = line.substring(0, i).trim(); val v = line.substring(i + 1).trim()
            if (v == "(saved)") keptHeaders[k]?.let { k to it } else if (k.isNotEmpty() && v.isNotEmpty()) k to v else null
        }.toMap()
        return WebhookConfig(
            id = existing?.id ?: UUID.randomUUID().toString(), name = name.trim(), url = url.trim(),
            enabled = existing?.enabled ?: true, authType = authType,
            authToken = token.ifBlank { existing?.authToken }, authHeaderName = headerName.trim().ifEmpty { null },
            customHeaders = parsed, types = types, categories = existing?.categories ?: emptySet(),
            payloadFormat = format, template = template.ifBlank { null }, includeRawMessage = raw,
            sendFullPhoneNumbers = fullPhones, signingSecret = secret.ifBlank { existing?.signingSecret },
            allowInsecureLocalHttp = insecure, maxAttempts = existing?.maxAttempts ?: 8,
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (row == null) "Add webhook" else "Edit webhook") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Name") }, singleLine = true)
                OutlinedTextField(value = url, onValueChange = { url = it }, label = { Text("URL (https://...)") }, singleLine = true, isError = urlError != null, supportingText = { urlError?.let { Text(it) } })
                Muted("Authentication")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AuthType.entries.forEach { t -> FilterChip(selected = authType == t, onClick = { authType = t }, label = { Text(when (t) { AuthType.NONE -> "None"; AuthType.BEARER -> "Bearer"; AuthType.CUSTOM_HEADER -> "Header" }) }) }
                }
                if (authType == AuthType.CUSTOM_HEADER) OutlinedTextField(value = headerName, onValueChange = { headerName = it }, label = { Text("Header name, e.g. X-Api-Key") }, singleLine = true)
                if (authType != AuthType.NONE) OutlinedTextField(value = token, onValueChange = { token = it }, label = { Text(if (existing?.authToken != null) "Token (saved; type to replace)" else "Token") }, singleLine = true)
                OutlinedTextField(value = secret, onValueChange = { secret = it }, label = { Text(if (existing?.signingSecret != null) "Signing secret (saved; type to replace)" else "Signing secret (optional, HMAC-SHA256)") }, singleLine = true)
                OutlinedTextField(value = headersText, onValueChange = { headersText = it }, label = { Text("Extra headers, one per line: Name: value") }, minLines = 2)
                Muted("Payload")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = format == PayloadFormat.STANDARD, onClick = { format = PayloadFormat.STANDARD }, label = { Text("Standard JSON") })
                    FilterChip(selected = format == PayloadFormat.TEMPLATE, onClick = { format = PayloadFormat.TEMPLATE }, label = { Text("Template") })
                }
                if (format == PayloadFormat.TEMPLATE) OutlinedTextField(value = template, onValueChange = { template = it }, label = { Text("Template, e.g. {\"amount\":\"{{amount}}\"}") }, minLines = 3)
                Muted("Send only these types (none selected means all)")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TxType.entries.forEach { t -> FilterChip(selected = t in types, onClick = { types = if (t in types) types - t else types + t }, label = { Text(humanize(t.name)) }) }
                }
                SwitchRow("Include the original SMS text", "Off by default. The raw message can contain names and numbers.", raw) { raw = it }
                SwitchRow("Send full phone numbers", "Off by default. Numbers are masked, e.g. 0712***678.", fullPhones) { fullPhones = it }
                SwitchRow("Allow plain http for a local address", "Only for localhost or private-network testing.", insecure) { insecure = it }
                testMsg?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                OutlinedButton(enabled = valid, onClick = { scope.launch { testMsg = "Testing..."; testMsg = vm.testWebhook(build()).message } }) { Text("Test this endpoint") }
            }
        },
        confirmButton = { TextButton(enabled = valid, onClick = { vm.saveWebhook(build()); onDismiss() }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun SwitchRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(title, style = MaterialTheme.typography.bodyMedium); Muted(subtitle) }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
