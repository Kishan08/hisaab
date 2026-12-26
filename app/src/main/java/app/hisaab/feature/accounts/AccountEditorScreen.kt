package app.hisaab.feature.accounts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Unarchive
import androidx.compose.material3.AlertDialog
import app.hisaab.core.designsystem.component.ActionChip
import androidx.compose.material3.Button
import app.hisaab.core.designsystem.component.HisaabChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.hisaab.core.designsystem.component.IconBadge
import app.hisaab.core.designsystem.theme.CategoryTone
import app.hisaab.core.model.Account
import app.hisaab.core.model.AccountType
import app.hisaab.core.model.Money
import app.hisaab.core.model.MoneyFormat
import app.hisaab.core.ui.AppIcons
import app.hisaab.core.ui.ConfirmDialog
import app.hisaab.core.ui.DatePickDialog
import app.hisaab.core.ui.Dates
import app.hisaab.core.ui.HisaabTopBar
import app.hisaab.core.ui.SectionLabel
import app.hisaab.core.ui.label
import app.hisaab.core.ui.tonePair
import app.hisaab.domain.repository.AccountRepository
import app.hisaab.domain.repository.InUseException
import dagger.hilt.android.lifecycle.HiltViewModel
import app.hisaab.core.ui.SnapshotValue
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.LocalDate
import javax.inject.Inject

data class AccountForm(
    val name: String = "",
    val type: AccountType = AccountType.SAVINGS,
    val institution: String = "",
    val last4: String = "",
    /** For credit cards this is the amount owed, saved as a negative balance. */
    val openingText: String = "",
    val openingDate: LocalDate? = null,
) {
    val owes: Boolean get() = type == AccountType.CREDIT_CARD

    fun openingError(): String? =
        if (openingText.isBlank()) null
        else if (MoneyFormat.parse(openingText) == null) "Enter a valid amount, e.g. 25000" else null

    fun opening(): Money {
        val m = MoneyFormat.parse(openingText) ?: Money.ZERO
        return if (owes) -m else m
    }
}

data class AccountEditorUiState(
    val loading: Boolean = true,
    val original: Account? = null,
    val form: AccountForm = AccountForm(),
    val showErrors: Boolean = false,
    val inUse: Boolean = false,
    val message: String? = null,
    val done: Boolean = false,
    val today: LocalDate = LocalDate.MIN,
) {
    val isEdit get() = original != null
    val nameError get() = if (showErrors && form.name.isBlank()) "Enter a name" else null
}

@HiltViewModel
class AccountEditorViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val repo: AccountRepository,
    private val clock: Clock,
) : ViewModel() {
    private val id: Long = savedState.get<Long>("id") ?: 0L
    /** Snapshot state so text fields type reliably (see SnapshotValue). */
    private val _state = SnapshotValue(AccountEditorUiState(today = LocalDate.now(clock)))
    val state: AccountEditorUiState get() = _state.value

    init {
        viewModelScope.launch {
            val a = if (id != 0L) repo.get(id) else null
            if (id != 0L && a == null) {
                _state.update { it.copy(loading = false, done = true) }
                return@launch
            }
            _state.update {
                it.copy(
                    loading = false,
                    original = a,
                    form = a?.let { acc ->
                        val shown = if (acc.type == AccountType.CREDIT_CARD) -acc.openingBalance else acc.openingBalance
                        AccountForm(
                            name = acc.name,
                            type = acc.type,
                            institution = acc.institution.orEmpty(),
                            last4 = acc.maskLast4.orEmpty(),
                            openingText = if (acc.openingBalance.isZero) "" else MoneyFormat.format(shown, acc.currency, showSymbol = false).replace(",", ""),
                            openingDate = acc.openingBalanceDate?.atZone(clock.zone)?.toLocalDate(),
                        )
                    } ?: AccountForm(),
                )
            }
        }
    }

    private fun edit(block: (AccountForm) -> AccountForm) = _state.update { it.copy(form = block(it.form)) }
    fun setName(v: String) = edit { it.copy(name = v.take(40)) }
    fun setType(v: AccountType) = edit { it.copy(type = v) }
    fun setInstitution(v: String) = edit { it.copy(institution = v.take(40)) }
    fun setLast4(v: String) = edit { it.copy(last4 = v.filter { it in '0'..'9' }.take(4)) }
    fun setOpening(v: String) = edit { it.copy(openingText = v.filter { c -> c.isDigit() || c == '.' || c == ',' }.take(18)) }
    fun setOpeningDate(v: LocalDate?) = edit { it.copy(openingDate = v) }
    fun messageShown() = _state.update { it.copy(message = null) }
    fun dismissInUse() = _state.update { it.copy(inUse = false) }

    fun save() {
        val s = _state.value
        val f = s.form
        if (f.name.isBlank() || f.openingError() != null) {
            _state.update { it.copy(showErrors = true) }
            return
        }
        viewModelScope.launch {
            val base = s.original ?: Account(name = f.name, type = f.type, color = defaultColor(f.type).name)
            val account = base.copy(
                name = f.name.trim(),
                type = f.type,
                institution = f.institution.trim().takeIf { it.isNotEmpty() },
                maskLast4 = f.last4.takeIf { it.isNotEmpty() },
                openingBalance = f.opening(),
                openingBalanceDate = f.openingDate?.atStartOfDay(clock.zone)?.toInstant(),
                icon = iconKey(f.type),
            )
            try {
                if (s.original == null) repo.add(account) else repo.update(account)
                _state.update { it.copy(done = true) }
            } catch (e: android.database.sqlite.SQLiteConstraintException) {
                _state.update { it.copy(message = "Another account already uses this bank and last 4 digits") }
            } catch (e: IllegalArgumentException) {
                _state.update { it.copy(message = e.message ?: "Couldn't save") }
            }
        }
    }

    fun setArchived(archived: Boolean) {
        val a = _state.value.original ?: return
        viewModelScope.launch {
            repo.setArchived(a.id, archived)
            _state.update { it.copy(done = true) }
        }
    }

    fun delete() {
        val a = _state.value.original ?: return
        viewModelScope.launch {
            try {
                repo.delete(a.id)
                _state.update { it.copy(done = true) }
            } catch (e: InUseException) {
                _state.update { it.copy(inUse = true) }
            }
        }
    }

    companion object {
        fun defaultColor(type: AccountType) = when (type) {
            AccountType.SAVINGS, AccountType.CURRENT -> CategoryTone.VIOLET
            AccountType.CREDIT_CARD -> CategoryTone.PINK
            AccountType.CASH -> CategoryTone.GREEN
            AccountType.WALLET -> CategoryTone.BLUE
            AccountType.OTHER -> CategoryTone.SLATE
        }

        fun iconKey(type: AccountType) = when (type) {
            AccountType.SAVINGS, AccountType.CURRENT -> "account_balance"
            AccountType.CREDIT_CARD -> "credit_card"
            AccountType.CASH -> "payments"
            AccountType.WALLET -> "account_balance_wallet"
            AccountType.OTHER -> "savings"
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AccountEditorScreen(onDone: () -> Unit, viewModel: AccountEditorViewModel = hiltViewModel()) {
    val ui = viewModel.state
    val snackbar = remember { SnackbarHostState() }
    var confirmDelete by remember { mutableStateOf(false) }
    var pickDate by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(ui.done) { if (ui.done) onDone() }
    LaunchedEffect(ui.message) { ui.message?.let { snackbar.showSnackbar(it); viewModel.messageShown() } }
    val f = ui.form

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            HisaabTopBar(
                title = if (ui.isEdit) "Edit account" else "New account",
                onBack = onDone,
                actions = { TextButton(onClick = viewModel::save, enabled = !ui.loading) { Text("Save") } },
            )
        },
    ) { padding ->
        if (ui.loading) return@Scaffold
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                val tone = tonePair(ui.original?.color ?: AccountEditorViewModel.defaultColor(f.type).name)
                IconBadge(AppIcons.forAccountType(f.type), tone.container, tone.content, size = 56)
                HisaabTextField(
                    value = f.name,
                    onValueChange = viewModel::setName,
                    label = { Text("Name") },
                    placeholder = { Text("e.g. HDFC Savings") },
                    singleLine = true,
                    isError = ui.nameError != null,
                    supportingText = ui.nameError?.let { { Text(it) } },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                    modifier = Modifier.weight(1f),
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionLabel("Type")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AccountType.entries.forEach { t ->
                        HisaabChip(
                            selected = f.type == t,
                            onClick = { viewModel.setType(t) },
                            label = { Text(t.label) },
                            leadingIcon = { Icon(AppIcons.forAccountType(t), contentDescription = null, Modifier.size(18.dp)) },
                        )
                    }
                }
            }

            if (f.type != AccountType.CASH) {
                HisaabTextField(
                    value = f.institution,
                    onValueChange = viewModel::setInstitution,
                    label = { Text("Bank or provider (optional)") },
                    placeholder = { Text("e.g. HDFC Bank") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                    modifier = Modifier.fillMaxWidth(),
                )
                HisaabTextField(
                    value = f.last4,
                    onValueChange = viewModel::setLast4,
                    label = { Text("Last 4 digits (optional)") },
                    supportingText = { Text("Helps match bank SMS later. Only the last 4 are stored.") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            HisaabTextField(
                value = f.openingText,
                onValueChange = viewModel::setOpening,
                label = { Text(if (f.owes) "Amount owed now (optional)" else "Opening balance (optional)") },
                prefix = { Text("₹ ") },
                singleLine = true,
                isError = ui.showErrors && f.openingError() != null,
                supportingText = {
                    Text(
                        (if (ui.showErrors) f.openingError() else null)
                            ?: if (f.owes) "Unpaid card amount; shown as a negative balance." else "Balance before the transactions you record here.",
                    )
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth(),
            )

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SectionLabel("Balance as of")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ActionChip(
                        onClick = { pickDate = true },
                        label = { Text(f.openingDate?.let { Dates.day(it, ui.today) } ?: "Start of records") },
                        leadingIcon = { Icon(Icons.Outlined.CalendarToday, contentDescription = null, Modifier.size(18.dp)) },
                    )
                    if (f.openingDate != null) {
                        IconButton(onClick = { viewModel.setOpeningDate(null) }) { Icon(Icons.Outlined.Close, contentDescription = "Clear date") }
                    }
                }
                Text(
                    if (f.openingDate == null) "All transactions on this account count toward its balance."
                    else "Only transactions from this date count; earlier ones are already in the opening balance.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Button(onClick = viewModel::save, modifier = Modifier.fillMaxWidth()) { Text(if (ui.isEdit) "Save changes" else "Add account") }

            val original = ui.original
            if (original != null) {
                OutlinedButton(onClick = { viewModel.setArchived(!original.isArchived) }, modifier = Modifier.fillMaxWidth()) {
                    Icon(if (original.isArchived) Icons.Outlined.Unarchive else Icons.Outlined.Archive, contentDescription = null)
                    Text(if (original.isArchived) "  Unarchive" else "  Archive (keep history, hide when adding)")
                }
                OutlinedButton(onClick = { confirmDelete = true }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Outlined.DeleteOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                    Text("  Delete account", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }

    if (pickDate) DatePickDialog(f.openingDate ?: ui.today, onPick = viewModel::setOpeningDate, onDismiss = { pickDate = false }, maxDate = ui.today)
    if (confirmDelete) {
        ConfirmDialog(
            title = "Delete \"${ui.original?.name}\"?",
            message = "This can't be undone.",
            confirmLabel = "Delete",
            destructive = true,
            onConfirm = viewModel::delete,
            onDismiss = { confirmDelete = false },
        )
    }
    if (ui.inUse) {
        AlertDialog(
            onDismissRequest = viewModel::dismissInUse,
            title = { Text("Account has transactions") },
            text = { Text("Accounts with transactions can't be deleted. Archive it to hide it while keeping your history.") },
            confirmButton = { TextButton(onClick = { viewModel.dismissInUse(); viewModel.setArchived(true) }) { Text("Archive") } },
            dismissButton = { TextButton(onClick = viewModel::dismissInUse) { Text("Cancel") } },
        )
    }
}
