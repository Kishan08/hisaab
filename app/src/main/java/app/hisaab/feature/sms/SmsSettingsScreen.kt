package app.hisaab.feature.sms

import android.Manifest
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.FactCheck
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material.icons.outlined.Rule
import androidx.compose.material.icons.outlined.Sms
import androidx.compose.material.icons.outlined.Sms
import androidx.compose.material.icons.outlined.TableChart
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.RadioButton
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import app.hisaab.sms.ScanRange
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.hisaab.core.designsystem.component.HisaabTile
import app.hisaab.core.designsystem.component.IconBadge
import app.hisaab.core.designsystem.theme.CategoryTone
import app.hisaab.core.designsystem.theme.HisaabThemeExt
import app.hisaab.core.model.GeneralPrefs
import app.hisaab.core.ui.HisaabTopBar
import app.hisaab.data.preferences.UserPreferencesRepository
import app.hisaab.domain.repository.TransactionRepository
import app.hisaab.sms.BatchState
import app.hisaab.sms.SmsBatchRunner
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class SmsSettingsViewModel @Inject constructor(
    private val prefs: UserPreferencesRepository,
    private val batch: SmsBatchRunner,
    transactions: TransactionRepository,
) : ViewModel() {
    val general: StateFlow<GeneralPrefs?> = prefs.general.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val batchState: StateFlow<BatchState> = batch.state
    val unverified: StateFlow<Int> = transactions.observeUnverifiedCount().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    /** Turning monitoring on also reads existing messages once, so recent payments show up straight away. */
    fun setMonitoring(on: Boolean) = viewModelScope.launch {
        prefs.setSmsMonitoring(on)
        if (on) batch.scanInbox()
    }

    fun setNotifications(on: Boolean) = viewModelScope.launch { prefs.setNotificationsEnabled(on) }
    fun scan() = batch.scanInbox()
    fun scanOlder(range: ScanRange) = batch.scanOlder(range)
    fun importXml(uri: Uri) = batch.importXml(uri)
    fun importCsv(uri: Uri) = batch.importCsv(uri)
    fun dismissBatch() = batch.reset()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SmsSettingsScreen(
    onBack: () -> Unit,
    onReview: () -> Unit,
    onPaste: () -> Unit,
    onRules: () -> Unit,
    onMessages: () -> Unit,
    viewModel: SmsSettingsViewModel = hiltViewModel(),
) {
    val general by viewModel.general.collectAsStateWithLifecycle()
    val batch by viewModel.batchState.collectAsStateWithLifecycle()
    val unverified by viewModel.unverified.collectAsStateWithLifecycle()
    val permission = rememberSmsPermission { granted -> if (granted) viewModel.setMonitoring(true) }
    val notifPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) viewModel.setNotifications(true)
    }
    val pickXml = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(viewModel::importXml) }
    val pickCsv = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(viewModel::importCsv) }
    val prefs = general ?: return
    val running = batch is BatchState.Running
    val monitoring = prefs.smsMonitoring && permission.granted
    var choosingRange by rememberSaveable { mutableStateOf(false) }
    if (choosingRange) {
        ScanRangeDialog(
            onDismiss = { choosingRange = false },
            onScan = { range -> choosingRange = false; viewModel.scanOlder(range) },
        )
    }

    Scaffold(contentWindowInsets = WindowInsets(0), topBar = { HisaabTopBar("SMS detection", onBack) }) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            HisaabTile(Modifier.fillMaxWidth()) {
                Row(
                    Modifier.fillMaxWidth().toggleable(
                        value = monitoring,
                        role = Role.Switch,
                        onValueChange = { on ->
                            when {
                                !on -> viewModel.setMonitoring(false)
                                permission.granted -> viewModel.setMonitoring(true)
                                permission.permanentlyDenied -> permission.openSettings()
                                else -> permission.request()
                            }
                        },
                    ),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                        Text("Detect transactions from bank SMS", style = MaterialTheme.typography.titleMedium)
                        Text(
                            when {
                                monitoring -> "On. New bank messages are read as they arrive."
                                !permission.granted && prefs.smsMonitoring -> "SMS access was turned off in system settings."
                                else -> "Off. You can still paste or import messages below."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = monitoring, onCheckedChange = null)
                }
                if (permission.permanentlyDenied) {
                    Text(
                        "SMS access is blocked. Allow it in Hisaab's app settings under Permissions › SMS.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    OutlinedButton(onClick = permission.openSettings, modifier = Modifier.padding(top = 6.dp)) { Text("Open app settings") }
                }
                if (permission.granted) {
                    FlowRow(
                        Modifier.padding(top = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(onClick = viewModel::scan, enabled = !running) { Text("Scan new messages") }
                        OutlinedButton(onClick = { choosingRange = true }, enabled = !running) { Text("Scan older messages") }
                    }
                }
                BatchStatus(batch, onDismiss = viewModel::dismissBatch, onReview = onReview, modifier = Modifier.padding(top = 12.dp))
            }

            HisaabTile(Modifier.fillMaxWidth(), contentPadding = PaddingValues(vertical = 6.dp)) {
                LinkRow(Icons.Outlined.FactCheck, CategoryTone.YELLOW, "Needs confirming", if (unverified == 0) "Nothing waiting" else "$unverified waiting", onReview)
                LinkRow(Icons.Outlined.ContentPaste, CategoryTone.BLUE, "Paste an SMS", "Add a transaction from copied message text", onPaste)
                LinkRow(Icons.Outlined.FileOpen, CategoryTone.TEAL, "Import SMS backup (XML)", "From the \"SMS Backup & Restore\" app", { if (!running) pickXml.launch(arrayOf("text/xml", "application/xml", "*/*")) })
                LinkRow(Icons.Outlined.TableChart, CategoryTone.GREEN, "Import messages (CSV)", "Columns: sender, message, date", { if (!running) pickCsv.launch(arrayOf("text/csv", "text/comma-separated-values", "text/plain", "*/*")) })
                LinkRow(Icons.Outlined.Rule, CategoryTone.VIOLET, "Custom parser rules", "Teach Hisaab a bank format it doesn't know", onRules)
                LinkRow(Icons.Outlined.Sms, CategoryTone.SLATE, "Bank messages", "Stored SMS, including ones Hisaab couldn't read", onMessages)
            }

            HisaabTile(Modifier.fillMaxWidth()) {
                val hasNotifPermission = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                    androidx.core.content.ContextCompat.checkSelfPermission(
                        androidx.compose.ui.platform.LocalContext.current, Manifest.permission.POST_NOTIFICATIONS,
                    ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                val on = prefs.notificationsEnabled && hasNotifPermission
                Row(
                    Modifier.fillMaxWidth().toggleable(value = on, role = Role.Switch, onValueChange = { v ->
                        if (v && !hasNotifPermission && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            viewModel.setNotifications(v)
                        }
                    }),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                        Text("Notify me", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "For each detected transaction, with Confirm and Ignore buttons when Hisaab isn't sure.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = on, onCheckedChange = null)
                }
            }

            HisaabTile(Modifier.fillMaxWidth()) {
                val t = HisaabThemeExt.colors.tone(CategoryTone.GREEN)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    IconBadge(Icons.Outlined.Sms, t.container, t.content, size = 40)
                    Text("What happens to your messages", style = MaterialTheme.typography.titleMedium)
                }
                Text(
                    "Messages are read on this phone only. Hisaab picks out the amount, merchant, last 4 digits of the account and reference " +
                        "numbers. It keeps the text of bank messages in its encrypted database, so you can see where a transaction came from " +
                        "and spot formats it misses (Bank messages, above). OTPs, offers and messages from personal numbers are never kept. " +
                        "Hisaab can't delete or change your messages.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 10.dp),
                )
            }
        }
    }
}

@Composable
private fun LinkRow(icon: ImageVector, tone: CategoryTone, title: String, subtitle: String, onClick: () -> Unit) {
    val t = HisaabThemeExt.colors.tone(tone)
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        IconBadge(icon, t.container, t.content, size = 40)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Picks how far back to read. Already-recorded messages are skipped, so a wider range is always safe. */
@Composable
private fun ScanRangeDialog(onDismiss: () -> Unit, onScan: (ScanRange) -> Unit) {
    var selected by rememberSaveable { mutableStateOf(ScanRange.YEAR_1) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Scan older messages") },
        text = {
            Column {
                Text(
                    "Bank messages already on your phone are added to the month they happened in. " +
                        "Ones already recorded are skipped. Credits Hisaab isn't sure about wait in Needs confirming.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Column(Modifier.padding(top = 12.dp).selectableGroup()) {
                    ScanRange.entries.forEach { range ->
                        Row(
                            Modifier.fillMaxWidth()
                                .selectable(selected = range == selected, role = Role.RadioButton, onClick = { selected = range })
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = range == selected, onClick = null)
                            Text(range.label, Modifier.padding(start = 12.dp), style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onScan(selected) }) { Text("Scan") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
