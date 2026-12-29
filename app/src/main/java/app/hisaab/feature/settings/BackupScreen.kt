package app.hisaab.feature.settings

import app.hisaab.notifications.BudgetAlerts
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.hisaab.core.designsystem.component.HisaabTextField
import app.hisaab.core.designsystem.component.HisaabTile
import app.hisaab.core.designsystem.theme.HisaabThemeExt
import app.hisaab.core.ui.HisaabTopBar
import app.hisaab.data.backup.Backup
import app.hisaab.data.backup.BackupCodec
import app.hisaab.data.backup.BackupException
import app.hisaab.data.backup.BackupFiles
import app.hisaab.data.backup.BackupManager
import app.hisaab.data.backup.PasswordRequiredException
import app.hisaab.data.backup.RestoreResult
import app.hisaab.data.backup.TransactionCsv
import app.hisaab.data.backup.WrongPasswordException
import app.hisaab.schedule.MonthlyScheduler
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import java.util.Arrays
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A backup file that was read and checked, waiting for the user to confirm the restore. */
data class PendingRestore(val backup: Backup)

data class BackupUiState(
    val busy: Boolean = false,
    /** Set when the chosen file needs a password before it can be read. */
    val passwordFor: Uri? = null,
    val passwordError: String? = null,
    val pending: PendingRestore? = null,
    val result: RestoreResult? = null,
)

@HiltViewModel
class BackupViewModel @Inject constructor(
    private val manager: BackupManager,
    private val files: BackupFiles,
    private val scheduler: MonthlyScheduler,
    private val budgetAlerts: BudgetAlerts,
) : ViewModel() {
    private val _state = MutableStateFlow(BackupUiState())
    val state: StateFlow<BackupUiState> = _state.asStateFlow()
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    fun saveBackup(uri: Uri, password: CharArray?) = work("Backup saved", "Couldn't save the backup") {
        try {
            val bytes = withContext(Dispatchers.Default) { BackupCodec.encode(manager.create(includeSmsText = password != null), password) }
            files.write(uri, bytes)
        } finally {
            password?.let { Arrays.fill(it, ' ') }
        }
    }

    fun exportCsv(uri: Uri) = work("Transactions exported", "Couldn't export") {
        val text = TransactionCsv.write(manager.create())
        files.write(uri, BackupFiles.BOM + text.toByteArray(Charsets.UTF_8))
    }

    /** Reads a chosen file. Asks for a password if it's protected; otherwise shows what it contains. */
    fun open(uri: Uri, password: CharArray? = null) {
        _state.update { it.copy(busy = true, passwordError = null) }
        viewModelScope.launch {
            try {
                val bytes = files.read(uri)
                val backup = withContext(Dispatchers.Default) { BackupCodec.decode(bytes, password) }
                _state.update { it.copy(busy = false, passwordFor = null, pending = PendingRestore(backup)) }
            } catch (e: PasswordRequiredException) {
                _state.update { it.copy(busy = false, passwordFor = uri) }
            } catch (e: WrongPasswordException) {
                _state.update { it.copy(busy = false, passwordFor = uri, passwordError = "That password doesn't open this backup") }
            } catch (e: BackupException) {
                _state.update { it.copy(busy = false, passwordFor = null) }
                _message.value = e.message
            } catch (e: Exception) {
                _state.update { it.copy(busy = false, passwordFor = null) }
                _message.value = "Couldn't read the file"
            } finally {
                password?.let { Arrays.fill(it, ' ') }
            }
        }
    }

    fun confirmRestore() {
        val pending = _state.value.pending ?: return
        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            runCatching { manager.restore(pending.backup) }
                .onSuccess { r ->
                    _state.update { it.copy(busy = false, pending = null, result = r) }
                    runCatching { scheduler.schedule() }
                    runCatching { budgetAlerts.check(notify = false) }
                }
                .onFailure {
                    _state.update { it.copy(busy = false, pending = null) }
                    _message.value = "Restore failed. Nothing was changed."
                }
        }
    }

    fun cancel() = _state.update { it.copy(passwordFor = null, passwordError = null, pending = null, result = null) }

    fun messageShown() {
        _message.value = null
    }

    private fun work(ok: String, failed: String, block: suspend () -> Unit) {
        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            runCatching { block() }.onSuccess { _message.value = ok }.onFailure { _message.value = failed }
            _state.update { it.copy(busy = false) }
        }
    }
}

@Composable
fun BackupScreen(onBack: () -> Unit, viewModel: BackupViewModel = hiltViewModel()) {
    val ui by viewModel.state.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(message) { message?.let { snackbar.showSnackbar(it); viewModel.messageShown() } }

    var protect by remember { mutableStateOf(true) }
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    val passwordOk = !protect || (password.length >= BackupCodec.MIN_PASSWORD && password == confirm)
    var pendingPassword by remember { mutableStateOf<CharArray?>(null) }

    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val pw = pendingPassword
        pendingPassword = null
        if (uri != null) viewModel.saveBackup(uri, pw) else pw?.let { java.util.Arrays.fill(it, ' ') }
    }
    val csv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri -> uri?.let(viewModel::exportCsv) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { viewModel.open(it) } }
    val today = LocalDate.now()

    Scaffold(
        topBar = { HisaabTopBar("Backup & export", onBack) },
        snackbarHost = { SnackbarHost(snackbar) },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val w = HisaabThemeExt.colors.warningTone
            HisaabTile(Modifier.fillMaxWidth(), containerColor = w.container, contentColor = w.content) {
                Text(
                    "Your data is stored only on this phone, in an encrypted database whose key can't leave it. " +
                        "If you uninstall Hisaab, reset or lose the phone, a backup file is the only way to get your data back.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }

            HisaabTile(Modifier.fillMaxWidth()) {
                Text("Back up", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Everything: transactions, categories, accounts, rules, reports and settings, in one file you choose where to keep.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    Modifier.fillMaxWidth().padding(top = 8.dp).toggleable(protect, role = Role.Switch, onValueChange = { protect = it }),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f).padding(top = 8.dp, bottom = 8.dp, end = 16.dp)) {
                        Text("Protect with a password", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            if (protect) "Encrypted with AES-256, and includes your stored bank SMS. If you forget the password, nobody can open the backup, so keep it safe."
                            else "Without a password the backup leaves out your stored bank SMS.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = protect, onCheckedChange = null)
                }
                if (protect) {
                    HisaabTextField(
                        password, { password = it }, Modifier.fillMaxWidth(),
                        label = { Text("Password (at least ${BackupCodec.MIN_PASSWORD} characters)") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    )
                    HisaabTextField(
                        confirm, { confirm = it }, Modifier.fillMaxWidth().padding(top = 8.dp),
                        label = { Text("Repeat password") },
                        singleLine = true,
                        isError = confirm.isNotEmpty() && confirm != password,
                        supportingText = if (confirm.isNotEmpty() && confirm != password) ({ Text("Passwords don't match") }) else null,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    )
                }
                Button(
                    onClick = {
                        pendingPassword = if (protect) password.toCharArray() else null
                        save.launch("hisaab-backup-$today.json")
                    },
                    enabled = passwordOk && !ui.busy,
                    modifier = Modifier.padding(top = 12.dp),
                ) { Text("Save backup") }
            }

            HisaabTile(Modifier.fillMaxWidth()) {
                Text("Restore", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Adds what's in a backup to this phone. Nothing here is deleted, and transactions you already have are skipped.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(onClick = { pick.launch(arrayOf("application/json", "application/octet-stream", "text/plain")) }, enabled = !ui.busy, modifier = Modifier.padding(top = 12.dp)) {
                    Text("Choose backup file")
                }
            }

            HisaabTile(Modifier.fillMaxWidth()) {
                Text("Export transactions", style = MaterialTheme.typography.titleMedium)
                Text(
                    "A CSV file for spreadsheets with every transaction. It isn't password protected and can't be restored from.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(onClick = { csv.launch("hisaab-transactions-$today.csv") }, enabled = !ui.busy, modifier = Modifier.padding(top = 12.dp)) {
                    Text("Export CSV")
                }
                Text(
                    "Monthly reports can be saved as PDF or CSV from Insights → Monthly reports.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            if (ui.busy) CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
        }
    }

    ui.passwordFor?.let { uri ->
        var pw by remember(uri) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = viewModel::cancel,
            title = { Text("Backup password") },
            text = {
                HisaabTextField(
                    pw, { pw = it },
                    label = { Text("Password") },
                    singleLine = true,
                    isError = ui.passwordError != null,
                    supportingText = ui.passwordError?.let { e -> { Text(e) } },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                )
            },
            confirmButton = { TextButton(onClick = { viewModel.open(uri, pw.toCharArray()) }, enabled = pw.isNotEmpty() && !ui.busy) { Text("Open") } },
            dismissButton = { TextButton(onClick = viewModel::cancel) { Text("Cancel") } },
        )
    }

    ui.pending?.let { p ->
        val b = p.backup
        AlertDialog(
            onDismissRequest = viewModel::cancel,
            title = { Text("Restore this backup?") },
            text = {
                Text(
                    "Made ${java.time.Instant.ofEpochMilli(b.createdAtMillis).atZone(java.time.ZoneId.systemDefault()).toLocalDate()} with Hisaab ${b.appVersion}.\n\n" +
                        "${b.transactions.size} transactions, ${b.categories.size} categories, ${b.accounts.size} accounts, ${b.reports.size} report revisions.\n\n" +
                        "It will be added to what's on this phone; transactions you already have are skipped. Settings from the backup replace the current ones.",
                )
            },
            confirmButton = { TextButton(onClick = viewModel::confirmRestore, enabled = !ui.busy) { Text("Restore") } },
            dismissButton = { TextButton(onClick = viewModel::cancel) { Text("Cancel") } },
        )
    }

    ui.result?.let { r ->
        AlertDialog(
            onDismissRequest = viewModel::cancel,
            title = { Text("Restore finished") },
            text = {
                Text(
                    "Added ${r.transactionsAdded} transactions (${r.transactionsSkipped} already here), ${r.categoriesAdded} categories, " +
                        (if (r.groupsAdded > 0) "${r.groupsAdded} groups, " else "") +
                        "${r.accountsAdded} accounts, ${r.reportsAdded} report revisions and ${r.rulesAdded} rules" +
                        (if (r.smsTextAdded > 0) ", plus the text of ${r.smsTextAdded} bank messages." else "."),
                )
            },
            confirmButton = { TextButton(onClick = viewModel::cancel) { Text("OK") } },
        )
    }
}
