package app.hisaab.feature.sms

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Sms
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import app.hisaab.core.designsystem.component.HisaabChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import app.hisaab.core.designsystem.component.HisaabTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.hisaab.core.model.SmsParseResult
import app.hisaab.core.ui.ConfirmDialog
import app.hisaab.core.ui.Dates
import app.hisaab.core.ui.HisaabTopBar
import app.hisaab.core.designsystem.component.EmptyState
import app.hisaab.core.designsystem.component.HisaabTile
import app.hisaab.core.ui.copySensitive
import app.hisaab.data.backup.BackupFiles
import app.hisaab.data.database.HisaabDatabase
import app.hisaab.data.database.entity.SmsLogEntity
import app.hisaab.domain.reports.ReportCsv
import app.hisaab.parser.RejectReason
import app.hisaab.sms.BatchState
import app.hisaab.sms.SmsBatchRunner
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import javax.inject.Inject

/** Which stored messages to show. */
enum class SmsFilter(val label: String, val results: List<SmsParseResult>) {
    ALL("All", emptyList()),
    NOT_READ("Not read", listOf(SmsParseResult.NOT_FINANCIAL, SmsParseResult.FAILED)),
    TRANSACTIONS("Became transactions", listOf(SmsParseResult.PARSED)),
    DUPLICATES("Duplicates", listOf(SmsParseResult.DUPLICATE)),
}

data class SmsMessagesUiState(
    val filter: SmsFilter = SmsFilter.ALL,
    val query: String = "",
    val items: List<SmsLogEntity> = emptyList(),
    val storedCount: Int = 0,
    val today: LocalDate = LocalDate.MIN,
    val message: String? = null,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class SmsMessagesViewModel @Inject constructor(
    private val db: HisaabDatabase,
    private val batch: SmsBatchRunner,
    private val files: BackupFiles,
    private val clock: Clock,
) : ViewModel() {
    private val dao = db.smsLogDao()
    private val filter = MutableStateFlow(SmsFilter.ALL)
    private val query = MutableStateFlow("")
    private val message = MutableStateFlow<String?>(null)
    val batchState: StateFlow<BatchState> = batch.state

    private val items = combine(filter, query) { f, q -> f to q.trim() }.flatMapLatest { (f, q) ->
        dao.observeStored(allResults = f.results.isEmpty(), results = f.results.ifEmpty { listOf(SmsParseResult.PARSED) }, query = q, limit = LIMIT)
    }

    val state: StateFlow<SmsMessagesUiState> = combine(filter, query, items, dao.observeStoredCount(), message) { f, q, list, count, msg ->
        SmsMessagesUiState(f, q, list, count, LocalDate.now(clock), msg)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SmsMessagesUiState(today = LocalDate.now(clock)))

    fun setFilter(f: SmsFilter) { filter.value = f }
    fun setQuery(q: String) { query.value = q.take(60) }
    fun messageShown() { message.value = null }
    fun fillFromInbox() = batch.fillTextFromInbox()
    fun dismissBatch() = batch.reset()

    /** Opens the transaction a message became, if any. */
    suspend fun transactionFor(log: SmsLogEntity): Long? = db.transactionDao().findByFingerprint(log.fingerprint)?.id

    fun clearAll() = viewModelScope.launch {
        val n = dao.clearBodies()
        message.update { "Deleted the text of $n ${if (n == 1) "message" else "messages"}" }
    }

    fun export(uri: Uri) = viewModelScope.launch {
        val result = runCatching {
            val rows = dao.allStored()
            files.write(uri) { out ->
                out.write(BackupFiles.BOM)
                out.write(StoredSmsCsv.write(rows).toByteArray(Charsets.UTF_8))
            }
            rows.size
        }
        message.value = result.fold({ "Exported $it messages" }, { "Couldn't export: ${it.message}" })
    }

    companion object {
        /** The list shows the newest messages; search or export to see the rest. */
        const val LIMIT = 500
    }
}

/**
 * CSV of stored messages. The first three columns (sender, message, date) are what More › Bank SMS › Import messages
 * reads, so the file can be imported again; the rest describe what Hisaab made of each message.
 */
object StoredSmsCsv {
    private val HEADER = listOf("sender", "message", "date", "result", "reason", "template")

    fun write(rows: List<SmsLogEntity>): String = buildString {
        append(HEADER.joinToString(",")).append("\r\n")
        rows.forEach { r ->
            val cells = listOf(
                r.sender, r.body.orEmpty(), Instant.ofEpochMilli(r.receivedAt).toString(),
                r.parseResult.name, r.rejectReason.orEmpty(), r.templateId.orEmpty(),
            )
            append(cells.joinToString(",") { ReportCsv.cell(it) }).append("\r\n")
        }
    }

    fun fileName(today: LocalDate) = "hisaab-bank-sms-$today.csv"
}

private val timeFormat = DateTimeFormatter.ofPattern("h:mm a")

/** What Hisaab made of a message, in words. */
private fun SmsLogEntity.outcome(): String = when (parseResult) {
    SmsParseResult.PARSED -> "Became a transaction" + templateId?.takeIf { it != "generic" }?.let { " · $it format" }.orEmpty()
    SmsParseResult.DUPLICATE -> "Already recorded from another alert"
    SmsParseResult.FAILED -> "Read, but couldn't be saved"
    SmsParseResult.NOT_FINANCIAL -> when (rejectReason?.let { r -> RejectReason.entries.firstOrNull { it.name == r } }) {
        RejectReason.NO_AMOUNT -> "Not read: no amount found"
        RejectReason.NO_DIRECTION -> "Not read: couldn't tell money in from money out"
        RejectReason.NOT_COMPLETED -> "Skipped: failed, pending or scheduled payment"
        RejectReason.UNKNOWN_SENDER -> "Skipped: sender isn't a known bank and no account was named"
        else -> "Not read"
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SmsMessagesScreen(
    onBack: () -> Unit,
    onTransaction: (Long) -> Unit,
    onMakeRule: (Long) -> Unit,
    viewModel: SmsMessagesViewModel = hiltViewModel(),
) {
    val ui by viewModel.state.collectAsStateWithLifecycle()
    val batch by viewModel.batchState.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var menu by remember { mutableStateOf(false) }
    var confirmClear by rememberSaveable { mutableStateOf(false) }
    var expanded by rememberSaveable { mutableStateOf<Long?>(null) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri -> uri?.let(viewModel::export) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val context = LocalContext.current

    LaunchedEffect(ui.message) { ui.message?.let { snackbar.showSnackbar(it); viewModel.messageShown() } }

    if (confirmClear) {
        ConfirmDialog(
            title = "Delete stored SMS text?",
            message = "The text of ${ui.storedCount} messages is removed from Hisaab. Transactions stay, and your phone's messages aren't touched.",
            confirmLabel = "Delete",
            destructive = true,
            onConfirm = viewModel::clearAll,
            onDismiss = { confirmClear = false },
        )
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            HisaabTopBar("Bank messages", onBack, actions = {
                IconButton(onClick = { menu = true }) { Icon(Icons.Outlined.MoreVert, contentDescription = "More options") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text("Export as CSV") },
                        leadingIcon = { Icon(Icons.Outlined.FileDownload, null) },
                        enabled = ui.storedCount > 0,
                        onClick = { menu = false; export.launch(StoredSmsCsv.fileName(ui.today)) },
                    )
                    DropdownMenuItem(
                        text = { Text("Add text of older messages") },
                        leadingIcon = { Icon(Icons.Outlined.Sync, null) },
                        enabled = batch !is BatchState.Running,
                        onClick = { menu = false; viewModel.fillFromInbox() },
                    )
                    DropdownMenuItem(
                        text = { Text("Delete stored text") },
                        leadingIcon = { Icon(Icons.Outlined.Delete, null) },
                        enabled = ui.storedCount > 0,
                        onClick = { menu = false; confirmClear = true },
                    )
                }
            })
        },
    ) { padding ->
        LazyColumn(Modifier.padding(padding).fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp)) {
            item(key = "intro") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Bank SMS kept in Hisaab's encrypted database: ones that became transactions and ones it couldn't read. " +
                            "OTPs, offers and personal messages are never kept.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    BatchStatus(batch, onDismiss = viewModel::dismissBatch)
                    HisaabTextField(
                        value = ui.query,
                        onValueChange = viewModel::setQuery,
                        label = { Text("Search text or sender") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SmsFilter.entries.forEach { f ->
                            HisaabChip(selected = ui.filter == f, onClick = { viewModel.setFilter(f) }, label = { Text(f.label) })
                        }
                    }
                }
            }
            if (ui.items.isEmpty()) {
                item(key = "empty") {
                    EmptyState(
                        Icons.Outlined.Sms,
                        title = if (ui.storedCount == 0) "No messages stored yet" else "Nothing matches",
                        message = if (ui.storedCount == 0) "Bank SMS are kept from now on. Use “Add text of older messages” in the menu for ones already recorded."
                        else "Try another filter or search.",
                        modifier = Modifier.padding(top = 32.dp),
                    )
                }
            }
            items(ui.items, key = { it.id }) { log ->
                val open = expanded == log.id
                HisaabTile(Modifier.fillMaxWidth().padding(top = 10.dp), contentPadding = PaddingValues(14.dp), onClick = { expanded = if (open) null else log.id }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(log.sender, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                        val at = Instant.ofEpochMilli(log.receivedAt).atZone(java.time.ZoneId.systemDefault())
                        Text(
                            "${Dates.day(at.toLocalDate(), ui.today)}, ${at.toLocalTime().format(timeFormat)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(log.outcome(), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 2.dp))
                    if (open) {
                        SelectionContainer { Text(log.body.orEmpty(), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp)) }
                        FlowRow(Modifier.padding(top = 4.dp)) {
                            TextButton(onClick = { copySensitive(context, log.body.orEmpty()) }) { Text("Copy") }
                            if (log.parseResult == SmsParseResult.PARSED || log.parseResult == SmsParseResult.DUPLICATE) {
                                TextButton(onClick = { scope.launch { viewModel.transactionFor(log)?.let(onTransaction) } }) { Text("Open transaction") }
                            } else {
                                TextButton(onClick = { onMakeRule(log.id) }) { Text("Make a rule from this") }
                            }
                        }
                    } else {
                        Text(
                            log.body.orEmpty(),
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                }
            }
            if (ui.items.size == SmsMessagesViewModel.LIMIT) {
                item(key = "more") {
                    Text(
                        "Showing the newest ${SmsMessagesViewModel.LIMIT}. Search, or export as CSV to see all ${ui.storedCount}.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 16.dp),
                    )
                }
            }
        }
    }
}
