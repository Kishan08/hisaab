package app.hisaab.feature.recurring

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import app.hisaab.core.designsystem.component.HisaabChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import app.hisaab.core.designsystem.component.HisaabTextField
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
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.hisaab.core.model.Account
import app.hisaab.core.model.Category
import app.hisaab.core.model.CategoryKind
import app.hisaab.core.model.Money
import app.hisaab.core.model.MoneyFormat
import app.hisaab.core.model.RecurringRule
import app.hisaab.core.model.TxnType
import app.hisaab.core.ui.ConfirmDialog
import app.hisaab.core.ui.Dates
import app.hisaab.core.ui.HisaabTopBar
import app.hisaab.core.ui.SnapshotValue
import app.hisaab.data.repository.RecurringRepository
import app.hisaab.domain.recurring.RecurringSchedule
import app.hisaab.domain.repository.AccountRepository
import app.hisaab.domain.repository.CategoryRepository
import app.hisaab.domain.repository.TransactionRepository
import app.hisaab.domain.transactions.EntryHistory
import app.hisaab.feature.transactions.editor.AccountDropdown
import app.hisaab.feature.transactions.editor.CategoryPicker
import app.hisaab.feature.transactions.editor.TransactionForm
import app.hisaab.schedule.MonthlyTasks
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import javax.inject.Inject

data class RecurringForm(
    val type: TxnType = TxnType.EXPENSE,
    val name: String = "",
    val amountText: String = "",
    val categoryId: Long? = null,
    val accountId: Long? = null,
    val dayOfMonth: Int = 1,
    val countInNextMonth: Boolean = false,
    val startMonth: YearMonth,
    /** Number of payments; blank repeats until stopped. */
    val paymentsText: String = "",
    val notes: String = "",
)

data class RecurringEditorUiState(
    val loading: Boolean = true,
    val original: RecurringRule? = null,
    val form: RecurringForm,
    val errors: Map<String, String> = emptyMap(),
    /** Set while asking about this month's entry: the amount it was logged with. */
    val amountPrompt: Money? = null,
    val confirmDelete: Boolean = false,
    val message: String? = null,
    val done: Boolean = false,
) {
    val isEdit get() = original != null

    /** The start can move only until the first entry is logged. */
    val canChangeStart get() = original?.postedThrough == null
}

@HiltViewModel
class RecurringEditorViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val repo: RecurringRepository,
    private val transactions: TransactionRepository,
    private val tasks: MonthlyTasks,
    categories: CategoryRepository,
    accounts: AccountRepository,
    private val clock: Clock,
) : ViewModel() {
    private val id: Long = savedState.get<Long>("id") ?: 0L
    private val fromTransactionId: Long = savedState.get<Long>("fromTransactionId") ?: 0L
    val thisMonth: YearMonth = YearMonth.now(clock)

    private val local = SnapshotValue(RecurringEditorUiState(form = RecurringForm(startMonth = thisMonth)))
    val state: RecurringEditorUiState get() = local.value

    val expenseCategories: StateFlow<List<Category>> =
        categories.observe(CategoryKind.EXPENSE).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val incomeCategories: StateFlow<List<Category>> =
        categories.observe(CategoryKind.INCOME).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val accounts: StateFlow<List<Account>> =
        accounts.observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private var history = EntryHistory()

    init {
        viewModelScope.launch {
            history = transactions.entryHistory()
            when {
                id != 0L -> {
                    val rule = repo.get(id)
                    if (rule == null) local.update { it.copy(done = true) }
                    else local.update { it.copy(loading = false, original = rule, form = formOf(rule)) }
                }
                fromTransactionId != 0L -> {
                    val t = transactions.get(fromTransactionId)
                    val form = if (t == null) state.form else {
                        val local = t.occurredAt.atZone(t.zoneId)
                        RecurringForm(
                            type = if (t.type == TxnType.INCOME) TxnType.INCOME else TxnType.EXPENSE,
                            name = t.merchant ?: t.description.orEmpty(),
                            amountText = amountText(t.amount),
                            categoryId = t.categoryId,
                            accountId = t.accountId,
                            dayOfMonth = local.dayOfMonth,
                            countInNextMonth = t.type == TxnType.INCOME && t.attributedMonth != YearMonth.from(local),
                            startMonth = YearMonth.from(local),
                            notes = t.notes.orEmpty(),
                        )
                    }
                    local.update { it.copy(loading = false, form = form) }
                }
                else -> local.update { it.copy(loading = false) }
            }
        }
    }

    private fun formOf(rule: RecurringRule) = RecurringForm(
        type = rule.type,
        name = rule.name,
        amountText = rule.amounts.lastOrNull()?.amount?.let(::amountText).orEmpty(),
        categoryId = rule.categoryId,
        accountId = rule.accountId,
        dayOfMonth = rule.dayOfMonth,
        countInNextMonth = rule.countInNextMonth,
        startMonth = rule.startMonth,
        paymentsText = rule.endMonth?.let { (ChronoUnit.MONTHS.between(rule.startMonth, it) + 1).toString() }.orEmpty(),
        notes = rule.notes.orEmpty(),
    )

    private fun amountText(m: Money) = MoneyFormat.format(m, showSymbol = false).replace(",", "")

    private fun edit(field: String? = null, block: (RecurringForm) -> RecurringForm) =
        local.update { it.copy(form = block(it.form), errors = if (field == null) it.errors else it.errors - field) }

    fun setType(type: TxnType) = edit(F_CATEGORY) {
        if (it.type == type) it else it.copy(type = type, categoryId = null, countInNextMonth = type == TxnType.INCOME && suggestNextMonth(it.dayOfMonth))
    }
    fun setName(v: String) = edit(F_NAME) { it.copy(name = v.take(40)) }
    fun setAmount(v: String) = edit(F_AMOUNT) { it.copy(amountText = v.take(16)) }
    fun setCategory(id: Long) = edit(F_CATEGORY) { it.copy(categoryId = id) }
    fun setAccount(id: Long?) = edit { it.copy(accountId = id) }
    fun setDay(day: Int) = edit {
        // Keep following the suggestion until the user sets the switch themselves.
        val followSuggestion = it.type == TxnType.INCOME && it.countInNextMonth == suggestNextMonth(it.dayOfMonth)
        it.copy(dayOfMonth = day, countInNextMonth = if (followSuggestion) suggestNextMonth(day) else it.countInNextMonth)
    }
    fun setCountInNextMonth(v: Boolean) = edit { it.copy(countInNextMonth = v) }
    fun setStart(m: YearMonth) = edit { it.copy(startMonth = m) }
    fun setPayments(v: String) = edit(F_PAYMENTS) { it.copy(paymentsText = v.filter(Char::isDigit).take(3)) }
    fun setNotes(v: String) = edit { it.copy(notes = v.take(200)) }
    fun messageShown() = local.update { it.copy(message = null) }

    fun frequentCategoryIds(type: TxnType): List<Long> = history.frequentCategories(type)

    private fun suggestNextMonth(day: Int) = day >= RecurringSchedule.NEXT_MONTH_SUGGESTED_FROM_DAY

    /** Months the start can be set to. */
    fun startChoices(): List<YearMonth> {
        val first = minOf(state.form.startMonth, thisMonth)
        return (0..(ChronoUnit.MONTHS.between(first, thisMonth) + 12)).map { first.plusMonths(it) }
    }

    /** How many entries saving would log right away (their due date has passed). */
    fun dueOnSave(): Int {
        // "Make recurring" counts past months as handled; an edit fills in past months only before the first entry.
        if (fromTransactionId != 0L || (state.isEdit && !state.canChangeStart)) return 0
        val rule = draft(Money(1)) ?: return 0
        return RecurringSchedule.dueMonths(rule, clock.instant().atZone(clock.zone)).size
    }

    private fun draft(amount: Money): RecurringRule? {
        val f = state.form
        val category = f.categoryId ?: return null
        val payments = f.paymentsText.toLongOrNull()?.takeIf { it > 0 }
        val account = accounts.value.firstOrNull { it.id == f.accountId }
        val base = state.original ?: RecurringRule(name = "", type = f.type, categoryId = category, dayOfMonth = 1, startMonth = f.startMonth)
        return base.copy(
            name = f.name.trim(),
            type = f.type,
            categoryId = category,
            accountId = f.accountId,
            paymentMethod = TransactionForm.defaultMethodFor(account?.type),
            notes = f.notes.trim().ifEmpty { null },
            dayOfMonth = f.dayOfMonth,
            countInNextMonth = f.type == TxnType.INCOME && f.countInNextMonth,
            startMonth = f.startMonth,
            endMonth = payments?.let { f.startMonth.plusMonths(it - 1) },
            amounts = base.amounts.ifEmpty { listOf(app.hisaab.core.model.RecurringAmount(f.startMonth, amount)) },
        )
    }

    fun save() {
        val f = state.form
        val amount = MoneyFormat.parse(f.amountText)
        val errors = buildMap {
            if (f.name.isBlank()) put(F_NAME, "Enter a name, e.g. Home loan EMI")
            if (amount == null || !amount.isPositive) put(F_AMOUNT, "Enter an amount more than zero")
            if (f.categoryId == null) put(F_CATEGORY, "Choose a category")
            if (f.paymentsText.isNotEmpty() && (f.paymentsText.toIntOrNull() ?: 0) < 1) put(F_PAYMENTS, "At least 1 payment")
        }
        if (errors.isNotEmpty() || amount == null) return local.update { it.copy(errors = errors) }
        val rule = draft(amount) ?: return
        viewModelScope.launch {
            try {
                val original = state.original
                if (original == null) {
                    repo.create(rule, amount, fromTransactionId.takeIf { it != 0L })
                    finish()
                    return@launch
                }
                if (amount == original.amounts.lastOrNull()?.amount) {
                    repo.update(rule)
                    finish()
                    return@launch
                }
                // Ask once if this month's entry is already logged with another amount.
                val logged = repo.loggedThisMonth(original.id)
                if (logged != null && logged.amount != amount) local.update { it.copy(amountPrompt = logged.amount) }
                else saveEdit(includeThisMonth = true)
            } catch (e: IllegalArgumentException) {
                local.update { it.copy(message = e.message ?: "Couldn't save") }
            }
        }
    }

    /** Answer to the amount question: change this month's logged entry too, or start the new amount next month. */
    fun saveEdit(includeThisMonth: Boolean) {
        val amount = MoneyFormat.parse(state.form.amountText) ?: return
        val rule = draft(amount) ?: return
        local.update { it.copy(amountPrompt = null) }
        viewModelScope.launch {
            repo.update(rule)
            repo.changeAmount(rule.id, amount, includeThisMonth)
            finish()
        }
    }

    fun dismissAmountPrompt() = local.update { it.copy(amountPrompt = null) }

    fun setPaused(paused: Boolean) {
        val original = state.original ?: return
        viewModelScope.launch {
            repo.setPaused(original.id, paused)
            finish()
        }
    }

    fun requestDelete() = local.update { it.copy(confirmDelete = true) }
    fun dismissDelete() = local.update { it.copy(confirmDelete = false) }
    fun delete() {
        val original = state.original ?: return
        viewModelScope.launch {
            repo.delete(original.id)
            finish()
        }
    }

    /** Logs anything now due and moves the alarm to the next due date. */
    private suspend fun finish() {
        runCatching { tasks.run(notify = false) }
        local.update { it.copy(done = true, confirmDelete = false) }
    }

    companion object {
        const val F_NAME = "name"
        const val F_AMOUNT = "amount"
        const val F_CATEGORY = "category"
        const val F_PAYMENTS = "payments"
    }
}

@Composable
fun RecurringEditorScreen(onDone: () -> Unit, viewModel: RecurringEditorViewModel = hiltViewModel()) {
    val ui = viewModel.state
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(ui.done) { if (ui.done) onDone() }
    LaunchedEffect(ui.message) { ui.message?.let { snackbar.showSnackbar(it); viewModel.messageShown() } }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            HisaabTopBar(
                title = if (ui.isEdit) "Edit recurring" else "New recurring",
                onBack = onDone,
                actions = { TextButton(onClick = viewModel::save, enabled = !ui.loading) { Text("Save") } },
            )
        },
    ) { padding ->
        if (!ui.loading) EditorBody(ui, viewModel, Modifier.padding(padding))
    }

    ui.amountPrompt?.let { logged ->
        val newAmount = MoneyFormat.parse(ui.form.amountText)?.let { MoneyFormat.format(it) }.orEmpty()
        AlertDialog(
            onDismissRequest = viewModel::dismissAmountPrompt,
            title = { Text("This month is already logged") },
            text = {
                Text(
                    "${Dates.month(viewModel.thisMonth)} was logged as ${MoneyFormat.format(logged)}. Change it to $newAmount too, " +
                        "or start $newAmount from next month? Earlier months stay as they are.",
                )
            },
            confirmButton = { TextButton(onClick = { viewModel.saveEdit(includeThisMonth = true) }) { Text("Change this month too") } },
            dismissButton = { TextButton(onClick = { viewModel.saveEdit(includeThisMonth = false) }) { Text("From next month") } },
        )
    }

    if (ui.confirmDelete) {
        ConfirmDialog(
            title = "Delete \"${ui.original?.name}\"?",
            message = "Nothing more is logged. Entries already logged stay in your transactions.",
            confirmLabel = "Delete",
            destructive = true,
            onConfirm = viewModel::delete,
            onDismiss = viewModel::dismissDelete,
        )
    }
}

@Composable
private fun EditorBody(ui: RecurringEditorUiState, viewModel: RecurringEditorViewModel, modifier: Modifier) {
    val form = ui.form
    val categories by (if (form.type == TxnType.INCOME) viewModel.incomeCategories else viewModel.expenseCategories)
        .collectAsStateWithLifecycle()
    val accounts by viewModel.accounts.collectAsStateWithLifecycle()
    Column(
        modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(16.dp).padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(TxnType.EXPENSE to "Expense", TxnType.INCOME to "Income").forEach { (type, label) ->
                HisaabChip(selected = form.type == type, onClick = { viewModel.setType(type) }, label = { Text(label) }, enabled = !ui.isEdit)
            }
        }
        HisaabTextField(
            value = form.name,
            onValueChange = viewModel::setName,
            label = { Text("Name") },
            placeholder = { Text(if (form.type == TxnType.INCOME) "e.g. Salary" else "e.g. Home loan EMI, SIP") },
            singleLine = true,
            isError = RecurringEditorViewModel.F_NAME in ui.errors,
            supportingText = ui.errors[RecurringEditorViewModel.F_NAME]?.let { { Text(it) } },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            modifier = Modifier.fillMaxWidth(),
        )
        HisaabTextField(
            value = form.amountText,
            onValueChange = viewModel::setAmount,
            label = { Text("Amount every month") },
            singleLine = true,
            isError = RecurringEditorViewModel.F_AMOUNT in ui.errors,
            supportingText = (ui.errors[RecurringEditorViewModel.F_AMOUNT] ?: amountHistory(ui.original))?.let { { Text(it) } },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.fillMaxWidth(),
        )
        CategoryPicker(categories, form.categoryId, viewModel.frequentCategoryIds(form.type), null, ui.errors[RecurringEditorViewModel.F_CATEGORY], viewModel::setCategory)

        OptionDropdown("Day of the month", (1..31).toList(), form.dayOfMonth, { if (it == 31) "31 or last day" else it.toString() }, viewModel::setDay)
        if (form.dayOfMonth > 28) {
            Hint("In shorter months it's logged on the last day.")
        }
        if (form.type == TxnType.INCOME) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Count in the next month", style = MaterialTheme.typography.bodyLarge)
                    Hint("For salary paid at the end of the month that you spend next month.")
                }
                Switch(checked = form.countInNextMonth, onCheckedChange = viewModel::setCountInNextMonth)
            }
        }
        OptionDropdown("Starts", viewModel.startChoices(), form.startMonth, Dates::month, viewModel::setStart, enabled = ui.canChangeStart)
        val due = viewModel.dueOnSave()
        if (due > 0) Hint(if (due == 1) "This month's entry is already due, so it's logged when you save." else "$due entries are already due and are logged when you save.")
        HisaabTextField(
            value = form.paymentsText,
            onValueChange = viewModel::setPayments,
            label = { Text("Number of payments (optional)") },
            placeholder = { Text("Blank repeats until you stop it") },
            singleLine = true,
            isError = RecurringEditorViewModel.F_PAYMENTS in ui.errors,
            supportingText = ui.errors[RecurringEditorViewModel.F_PAYMENTS]?.let { { Text(it) } }
                ?: form.paymentsText.toLongOrNull()?.takeIf { it > 0 }?.let { n -> { Text("Last payment in ${Dates.month(form.startMonth.plusMonths(n - 1))}") } },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth(),
        )
        AccountDropdown(if (form.type == TxnType.INCOME) "Received in" else "Paid from", accounts, form.accountId, true, null, viewModel::setAccount)
        HisaabTextField(
            value = form.notes,
            onValueChange = viewModel::setNotes,
            label = { Text("Notes (optional)") },
            modifier = Modifier.fillMaxWidth(),
        )

        Button(onClick = viewModel::save, modifier = Modifier.fillMaxWidth()) { Text(if (ui.isEdit) "Save changes" else "Save recurring") }
        val original = ui.original
        if (original != null) {
            OutlinedButton(onClick = { viewModel.setPaused(!original.isPaused) }, modifier = Modifier.fillMaxWidth()) {
                Icon(if (original.isPaused) Icons.Outlined.PlayArrow else Icons.Outlined.Pause, contentDescription = null)
                Text(if (original.isPaused) "  Resume (from the next due date)" else "  Pause")
            }
            OutlinedButton(onClick = viewModel::requestDelete, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Outlined.DeleteOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                Text("  Delete recurring", color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

/** "₹25,000 from Jan 2026 · ₹27,000 from Mar 2026" when the amount has changed. */
private fun amountHistory(rule: RecurringRule?): String? =
    rule?.amounts?.takeIf { it.size > 1 }?.joinToString(" · ") { "${MoneyFormat.format(it.amount)} from ${Dates.month(it.fromMonth)}" }

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> OptionDropdown(
    label: String,
    options: List<T>,
    selected: T,
    text: (T) -> String,
    onSelect: (T) -> Unit,
    enabled: Boolean = true,
) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = expanded && enabled, onExpandedChange = { if (enabled) expanded = it }) {
        HisaabTextField(
            value = text(selected),
            onValueChange = {},
            readOnly = true,
            enabled = enabled,
            label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
            modifier = Modifier.fillMaxWidth().menuAnchor(MenuAnchorType.PrimaryNotEditable),
        )
        ExposedDropdownMenu(expanded = expanded && enabled, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(text = { Text(text(option)) }, onClick = { onSelect(option); expanded = false })
            }
        }
    }
}
