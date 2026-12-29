package app.hisaab.feature.transactions.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.hisaab.core.designsystem.component.FigureText
import app.hisaab.core.designsystem.component.HisaabTile
import app.hisaab.core.designsystem.theme.AmountLarge
import app.hisaab.core.designsystem.theme.HisaabThemeExt
import app.hisaab.core.model.Money
import app.hisaab.core.model.MoneyFormat
import app.hisaab.core.model.Transaction
import app.hisaab.core.model.TxnSource
import app.hisaab.core.model.TxnStatus
import app.hisaab.core.model.TxnType
import app.hisaab.core.model.sum
import app.hisaab.core.ui.CategoryBadge
import app.hisaab.core.ui.ConfirmDialog
import app.hisaab.core.ui.Dates
import app.hisaab.core.ui.DetailLine
import app.hisaab.core.ui.HisaabTopBar
import app.hisaab.core.ui.Lookups
import app.hisaab.core.ui.Tag
import app.hisaab.core.ui.label
import app.hisaab.core.ui.signedAmount
import app.hisaab.domain.repository.AccountRepository
import app.hisaab.domain.repository.CategoryRepository
import app.hisaab.domain.repository.TransactionRepository
import app.hisaab.feature.transactions.editor.title
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.Clock
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class DetailUiState(
    val loading: Boolean = true,
    val transaction: Transaction? = null,
    val lookups: Lookups = Lookups(),
    val today: LocalDate = LocalDate.MIN,
    val deleted: Boolean = false,
    /** Text of the SMS this came from, when it was kept. */
    val smsText: String? = null,
)

@HiltViewModel
class TransactionDetailViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val transactions: TransactionRepository,
    categories: CategoryRepository,
    accounts: AccountRepository,
    clock: Clock,
    db: app.hisaab.data.database.HisaabDatabase,
    private val recurring: app.hisaab.data.repository.RecurringRepository,
    private val notifier: app.hisaab.notifications.Notifier,
    private val budgetAlerts: app.hisaab.notifications.BudgetAlerts,
) : ViewModel() {
    private val id: Long = savedState.get<Long>("id") ?: 0L
    private val deleted = MutableStateFlow(false)

    private val smsText = transactions.observe(id)
        .map { it?.smsFingerprint }
        .distinctUntilChanged()
        .map { fp -> fp?.let { db.smsLogDao().find(it)?.body } }

    val state: StateFlow<DetailUiState> = combine(
        transactions.observe(id),
        categories.observeAll(),
        accounts.observeAll(includeArchived = true),
        deleted,
        smsText,
    ) { t, cats, accts, gone, text ->
        DetailUiState(false, t, Lookups.of(cats, accts), LocalDate.now(clock), deleted = gone || t == null, smsText = text)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DetailUiState())

    fun confirm() = viewModelScope.launch {
        transactions.confirm(id)
        budgetAlerts.checkSoon()
    }
    fun ignore() = viewModelScope.launch { transactions.ignore(id) }
    fun merge() = viewModelScope.launch { resolved(recurring.mergeDuplicate(id)) }
    fun keepBoth() = viewModelScope.launch {
        recurring.keepBoth(id)
        resolved(null)
        budgetAlerts.checkSoon()
    }

    /** Clears the duplicate's notification and the kept row's, whose Skip button no longer applies. */
    private fun resolved(keptId: Long?) {
        notifier.cancel(id)
        keptId?.let(notifier::cancel)
    }
    fun delete() = viewModelScope.launch {
        transactions.delete(id)
        deleted.value = true
    }
}

@Composable
fun TransactionDetailScreen(
    onBack: () -> Unit,
    onEdit: (Long) -> Unit,
    onMakeRecurring: (Long) -> Unit = {},
    onOpenRecurring: (Long) -> Unit = {},
    viewModel: TransactionDetailViewModel = hiltViewModel(),
) {
    val ui by viewModel.state.collectAsStateWithLifecycle()
    var confirmDelete by remember { mutableStateOf(false) }
    LaunchedEffect(ui.loading, ui.deleted) { if (!ui.loading && ui.deleted) onBack() }
    val t = ui.transaction

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = {
            HisaabTopBar(
                title = "Transaction",
                onBack = onBack,
                actions = {
                    if (t != null) {
                        IconButton(onClick = { onEdit(t.id) }) { Icon(Icons.Outlined.Edit, contentDescription = "Edit") }
                        IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete") }
                    }
                },
            )
        },
    ) { padding ->
        if (t == null) return@Scaffold
        DetailContent(t, ui, viewModel, onMakeRecurring, onOpenRecurring, Modifier.padding(padding))
    }

    if (confirmDelete) {
        ConfirmDialog(
            title = "Delete this transaction?",
            message = "It will be removed from all totals. This can't be undone.",
            confirmLabel = "Delete",
            destructive = true,
            onConfirm = viewModel::delete,
            onDismiss = { confirmDelete = false },
        )
    }
}

@Composable
private fun ItemRow(title: String, category: String?, amount: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            category?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Text(amount, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun DetailContent(
    t: Transaction,
    ui: DetailUiState,
    viewModel: TransactionDetailViewModel,
    onMakeRecurring: (Long) -> Unit,
    onOpenRecurring: (Long) -> Unit,
    modifier: Modifier,
) {
    val lookups = ui.lookups
    val c = HisaabThemeExt.colors
    val local = t.occurredAt.atZone(t.zoneId)
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (t.isPendingDuplicate) {
            HisaabTile(Modifier.fillMaxWidth(), containerColor = c.warningTone.container, contentColor = c.warningTone.content) {
                Text("Already logged?", style = MaterialTheme.typography.titleMedium)
                Text(
                    "A bank SMS and an entry you already have look like the same payment. Merge them into one, or keep both " +
                        "if they really are two payments. Not counted until you choose.",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { viewModel.merge() }) { Text("Merge") }
                    OutlinedButton(onClick = { viewModel.keepBoth() }) { Text("Keep both") }
                }
            }
        } else if (t.status == TxnStatus.UNVERIFIED) {
            HisaabTile(Modifier.fillMaxWidth(), containerColor = c.warningTone.container, contentColor = c.warningTone.content) {
                Text("Is this right?", style = MaterialTheme.typography.titleMedium)
                Text(
                    "It isn't counted in your totals until you confirm it.",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { viewModel.confirm() }) { Text("Confirm") }
                    OutlinedButton(onClick = { viewModel.ignore() }) { Text("Ignore") }
                }
            }
        }

        HisaabTile(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                CategoryBadge(lookups.category(t.categoryId), t.type, size = 64)
                Text(lookups.title(t), style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 12.dp))
                val amount = signedAmount(t.type, t.amount, t.currency, muted = t.status == TxnStatus.IGNORED)
                FigureText(amount.text, AmountLarge.copy(fontSize = 40.sp, lineHeight = 48.sp), color = amount.color)
                Text(
                    "${Dates.day(local.toLocalDate(), ui.today)}, ${Dates.time(local.toLocalTime())}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(Modifier.padding(top = 12.dp).align(Alignment.CenterHorizontally), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val sourceTone = when (t.source) {
                    TxnSource.SMS -> c.tone(app.hisaab.core.designsystem.theme.CategoryTone.BLUE)
                    TxnSource.RECURRING -> c.tone(app.hisaab.core.designsystem.theme.CategoryTone.GREEN)
                    else -> c.tone(app.hisaab.core.designsystem.theme.CategoryTone.SLATE)
                }
                Tag(t.source.label, sourceTone.container, sourceTone.content)
                when (t.status) {
                    TxnStatus.UNVERIFIED -> Tag(t.status.label, c.warningTone.container, c.warningTone.content)
                    TxnStatus.IGNORED -> Tag(t.status.label, MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.colorScheme.onSurfaceVariant)
                    TxnStatus.VERIFIED -> Unit
                }
            }
        }

        HisaabTile(Modifier.fillMaxWidth()) {
            DetailLine("Type", t.type.label)
            if (t.type == TxnType.TRANSFER) {
                DetailLine("From", lookups.account(t.accountId)?.name ?: "—")
                DetailLine("To", lookups.account(t.toAccountId)?.name ?: "—")
            } else {
                DetailLine("Category", lookups.categoryPath(t.categoryId) ?: "—")
                DetailLine(if (t.type == TxnType.INCOME) "Received in" else "Account", lookups.account(t.accountId)?.name ?: "—")
                DetailLine("Payment method", t.paymentMethod.label)
            }
            if (t.attributedMonth != java.time.YearMonth.from(local)) {
                DetailLine("Counted in", Dates.month(t.attributedMonth))
            }
            if (t.status == TxnStatus.IGNORED) {
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Ignored, so it isn't counted.", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    OutlinedButton(onClick = { viewModel.confirm() }) { Text("Count it") }
                }
            }
        }

        if (t.lines.isNotEmpty()) {
            HisaabTile(Modifier.fillMaxWidth()) {
                Text("Items", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(bottom = 4.dp))
                t.lines.forEach { line ->
                    ItemRow(line.title(), lookups.category(line.categoryId ?: t.categoryId)?.name, MoneyFormat.format(line.amount, t.currency))
                }
                val rest = t.amount - t.lines.map { it.amount }.sum()
                if (rest != Money.ZERO) ItemRow("Not in the items", lookups.category(t.categoryId)?.name, MoneyFormat.format(rest, t.currency))
            }
        }

        val ruleId = t.recurringRuleId
        if (ruleId != null) {
            HisaabTile(Modifier.fillMaxWidth()) {
                t.recurringMonth?.let { DetailLine("Recurring entry for", Dates.month(it)) }
                OutlinedButton(onClick = { onOpenRecurring(ruleId) }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    Text("Open recurring entry")
                }
            }
        } else if ((t.type == TxnType.EXPENSE || t.type == TxnType.INCOME) && t.status == TxnStatus.VERIFIED) {
            OutlinedButton(onClick = { onMakeRecurring(t.id) }, modifier = Modifier.fillMaxWidth()) {
                Text("Make recurring (log it every month)")
            }
        }

        if (t.notes != null || t.smsSender != null || t.upiRef != null || t.bankRef != null) {
            HisaabTile(Modifier.fillMaxWidth()) {
                t.notes?.let { DetailLine("Notes", it) }
                t.smsSender?.let { DetailLine("SMS sender", it) }
                t.upiRef?.let { DetailLine("UPI ref", it) }
                t.bankRef?.let { DetailLine("Bank ref", it) }
            }
        }

        ui.smsText?.let { text ->
            HisaabTile(Modifier.fillMaxWidth()) {
                Text("Original SMS", style = MaterialTheme.typography.titleSmall)
                androidx.compose.foundation.text.selection.SelectionContainer {
                    Text(
                        text,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }
        }
    }
}
