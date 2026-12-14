package ke.pesa.intelligence.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import ke.pesa.intelligence.PesaApplication
import ke.pesa.intelligence.core.common.NairobiTime
import ke.pesa.intelligence.export.Exporter
import ke.pesa.intelligence.forwarding.SyncScheduler
import ke.pesa.intelligence.sync.SyncException
import ke.pesa.intelligence.ui.AppViewModel
import ke.pesa.intelligence.ui.components.Muted
import ke.pesa.intelligence.ui.components.SectionCard
import ke.pesa.intelligence.ui.components.SectionTitle
import ke.pesa.intelligence.ui.components.formatDayTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

@Composable
fun BackendCard(vm: AppViewModel, notify: (String) -> Unit) {
    val context = LocalContext.current
    val c = (context.applicationContext as PesaApplication).container
    val scope = rememberCoroutineScope()
    val syncRecord by c.db.sync().observe().collectAsState(initial = null)
    var url by remember { mutableStateOf(c.settings.backendUrl) }
    var email by remember { mutableStateOf(c.settings.backendEmail) }
    var password by remember { mutableStateOf("") }
    var insecure by remember { mutableStateOf(c.settings.backendAllowInsecureLocal) }
    var signedIn by remember { mutableStateOf(c.sync.signedIn) }
    var auto by remember { mutableStateOf(c.settings.syncEnabled) }
    var busy by remember { mutableStateOf(false) }

    fun run(label: String, block: suspend () -> String) {
        busy = true
        scope.launch {
            val msg = try { withContext(Dispatchers.IO) { block() } } catch (e: SyncException) { e.message ?: "$label failed." }
            notify(msg); busy = false; signedIn = c.sync.signedIn
        }
    }

    SectionCard {
        SectionTitle("Your own server (optional)")
        Muted("Sync transactions, budgets and goals with a server you run yourself. The app works fully without it. Webhook secrets are never sent to the server.")
        OutlinedTextField(value = url, onValueChange = { url = it; c.settings.backendUrl = it }, label = { Text("Server address (https://...)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Allow plain http on a local network", Modifier.weight(1f), style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
            Switch(checked = insecure, onCheckedChange = { insecure = it; c.settings.backendAllowInsecureLocal = it })
        }
        if (!signedIn) {
            OutlinedTextField(value = email, onValueChange = { email = it }, label = { Text("Email") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = password, onValueChange = { password = it }, label = { Text("Password (not stored)") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = !busy && url.isNotBlank() && email.isNotBlank() && password.isNotEmpty(), onClick = {
                    val pw = password; password = ""
                    run("Sign-in") { c.sync.signIn(email, pw, register = false); "Signed in." }
                }) { Text("Sign in") }
                OutlinedButton(enabled = !busy && url.isNotBlank() && email.isNotBlank() && password.length >= 10, onClick = {
                    val pw = password; password = ""
                    run("Registration") { c.sync.signIn(email, pw, register = true); "Account created and signed in." }
                }) { Text("Create account") }
            }
        } else {
            Muted("Signed in as ${c.settings.backendEmail}")
            syncRecord?.let { r ->
                r.lastPullAt?.let { Muted("Last sync: " + formatDayTime(it)) }
                r.lastError?.let { Muted("Last error: $it") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = !busy, onClick = { run("Sync") { c.sync.sync().describe() } }) { Text(if (busy) "Working..." else "Sync now") }
                TextButton(onClick = { run("Sign-out") { c.sync.signOut(); SyncScheduler.apply(context, false); auto = false; "Signed out." } }) { Text("Sign out") }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Sync automatically every few hours", Modifier.weight(1f), style = androidx.compose.material3.MaterialTheme.typography.bodyMedium)
                Switch(checked = auto, onCheckedChange = { auto = it; c.settings.syncEnabled = it; SyncScheduler.apply(context, it) })
            }
        }
    }
}

@Composable
fun DataCard(vm: AppViewModel, notify: (String) -> Unit) {
    val context = LocalContext.current
    val c = (context.applicationContext as PesaApplication).container
    val scope = rememberCoroutineScope()
    val txs by vm.transactions.collectAsState()
    var passDialog by remember { mutableStateOf<String?>(null) } // "backup" | "restore" | "server-backup" | "server-restore"
    var pendingRestore by remember { mutableStateOf<ByteArray?>(null) }
    var busy by remember { mutableStateOf(false) }

    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val bytes = pendingBackup
        if (uri != null && bytes != null) {
            runCatching { context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } }
                .onSuccess { notify("Backup saved. Keep the passphrase safe: it cannot be recovered.") }
                .onFailure { notify("Could not save the backup file.") }
        }
        pendingBackup = null
    }
    val openLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val bytes = runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()
            if (bytes == null) notify("Could not read that file.") else { pendingRestore = bytes; passDialog = "restore" }
        }
    }

    SectionCard {
        SectionTitle("Export and backup")
        Muted("Exports open Android's share sheet; nothing is uploaded by the app. Spreadsheet cells that start with = + - @ are escaped.")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(enabled = txs.isNotEmpty(), onClick = { context.startActivity(Exporter.csv(context, txs)) }) { Text("Export CSV") }
            OutlinedButton(enabled = txs.isNotEmpty(), onClick = {
                val today = LocalDate.now(NairobiTime.ZONE)
                context.startActivity(Exporter.pdf(context, txs, today.withDayOfMonth(1), today, "Pesa Intelligence summary"))
            }) { Text("This month PDF") }
        }
        Muted("Encrypted backup of everything on this phone (messages, transactions, budgets, goals, webhook settings without secrets).")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { passDialog = "backup" }) { Text("Backup to file") }
            OutlinedButton(onClick = { openLauncher.launch(arrayOf("*/*")) }) { Text("Restore from file") }
        }
        if (c.sync.signedIn) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(enabled = !busy, onClick = { passDialog = "server-backup" }) { Text("Backup to server") }
                OutlinedButton(enabled = !busy, onClick = { passDialog = "server-restore" }) { Text("Restore from server") }
            }
        }
    }

    passDialog?.let { mode ->
        var pass by remember { mutableStateOf("") }
        var again by remember { mutableStateOf("") }
        val creating = mode == "backup" || mode == "server-backup"
        val ok = pass.length >= 8 && (!creating || pass == again)
        AlertDialog(
            onDismissRequest = { passDialog = null; pendingRestore = null },
            title = { Text(if (creating) "Choose a backup passphrase" else "Enter the backup passphrase") },
            text = {
                androidx.compose.foundation.layout.Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (creating) Muted("At least 8 characters. It is never stored, so a lost passphrase means a lost backup.")
                    else Muted("Restoring replaces everything currently on this phone.")
                    OutlinedTextField(value = pass, onValueChange = { pass = it }, label = { Text("Passphrase") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                    if (creating) OutlinedTextField(value = again, onValueChange = { again = it }, label = { Text("Repeat passphrase") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), isError = again.isNotEmpty() && again != pass)
                }
            },
            confirmButton = {
                TextButton(enabled = ok && !busy, onClick = {
                    val chars = pass.toCharArray(); passDialog = null; busy = true
                    scope.launch {
                        val msg = try {
                            when (mode) {
                                "backup" -> { pendingBackup = withContext(Dispatchers.Default) { c.backup.create(chars) }; saveLauncher.launch("pesa-backup-${LocalDate.now(NairobiTime.ZONE)}.pesabk"); "Choose where to save the backup." }
                                "server-backup" -> { val b = withContext(Dispatchers.Default) { c.backup.create(chars) }; withContext(Dispatchers.IO) { c.sync.uploadBackup(b, "phone backup") }; "Encrypted backup uploaded." }
                                "restore" -> "Restored ${c.backup.restore(chars, pendingRestore ?: ByteArray(0))} transactions. Re-enter webhook secrets and switch webhooks back on."
                                else -> { val d = withContext(Dispatchers.IO) { c.sync.downloadLatestBackup() }; if (d == null) "There is no backup on the server." else "Restored ${c.backup.restore(chars, d)} transactions. Re-enter webhook secrets and switch webhooks back on." }
                            }
                        } catch (e: ke.pesa.intelligence.backup.BackupException) { e.message ?: "Restore failed." }
                        catch (e: SyncException) { e.message ?: "Server error." }
                        chars.fill('0'); pendingRestore = null; busy = false; notify(msg)
                    }
                }) { Text(if (creating) "Create backup" else "Restore") }
            },
            dismissButton = { TextButton(onClick = { passDialog = null; pendingRestore = null }) { Text("Cancel") } },
        )
    }
}

/** Holds the encrypted bytes between creating a backup and the system "save as" screen returning. */
private var pendingBackup: ByteArray? = null
