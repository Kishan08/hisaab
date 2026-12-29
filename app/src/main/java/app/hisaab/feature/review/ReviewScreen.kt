package app.hisaab.feature.review

import app.hisaab.core.designsystem.component.CardSlice
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.hisaab.core.designsystem.component.EmptyState
import app.hisaab.core.model.Transaction
import app.hisaab.core.model.TxnType
import app.hisaab.core.ui.ConfirmDialog
import app.hisaab.core.ui.Dates
import app.hisaab.core.ui.HisaabTopBar
import app.hisaab.core.ui.Lookups
import app.hisaab.core.ui.TransactionRow
import app.hisaab.domain.repository.AccountRepository
import app.hisaab.domain.repository.CategoryRepository
import app.hisaab.domain.repository.TransactionRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.LocalDate
import javax.inject.Inject

data class ReviewUiState(
    val loading: Boolean = true,
    val items: List<Transaction> = emptyList(),
    val lookups: Lookups = Lookups(),
    val today: LocalDate = LocalDate.MIN,
)

@HiltViewModel
class ReviewViewModel @Inject constructor(
    private val transactions: TransactionRepository,
    private val recurring: app.hisaab.data.repository.RecurringRepository,
    private val notifier: app.hisaab.notifications.Notifier,
    private val budgetAlerts: app.hisaab.notifications.BudgetAlerts,
    categories: CategoryRepository,
    accounts: AccountRepository,
    clock: Clock,
) : ViewModel() {
    val state: StateFlow<ReviewUiState> = combine(
        transactions.observeUnverified(),
        categories.observeAll(),
        accounts.observeAll(includeArchived = true),
    ) { items, cats, accts ->
        ReviewUiState(false, items, Lookups.of(cats, accts), LocalDate.now(clock))
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ReviewUiState(today = LocalDate.now(clock)))

    fun confirm(id: Long) = viewModelScope.launch {
        transactions.confirm(id)
        budgetAlerts.checkSoon()
    }
    fun ignore(id: Long) = viewModelScope.launch { transactions.ignore(id) }
    fun merge(id: Long) = viewModelScope.launch {
        recurring.mergeDuplicate(id)?.let(notifier::cancel)
        notifier.cancel(id)
    }
    fun keepBoth(id: Long) = viewModelScope.launch {
        recurring.keepBoth(id)
        notifier.cancel(id)
        budgetAlerts.checkSoon()
    }

    /** Possible duplicates are left for the user to merge or keep, so one payment isn't counted twice by accident. */
    fun confirmAll() = viewModelScope.launch {
        state.value.items.filterNot { it.isPendingDuplicate }.forEach { transactions.confirm(it.id) }
        budgetAlerts.checkSoon()
    }
}

@Composable
fun ReviewScreen(onBack: () -> Unit, onOpen: (Long) -> Unit, viewModel: ReviewViewModel = hiltViewModel()) {
    val ui by viewModel.state.collectAsStateWithLifecycle()
    var confirmAll by remember { mutableStateOf(false) }
    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = {
            HisaabTopBar("Needs confirming", onBack, actions = {
                if (ui.items.size > 1) TextButton(onClick = { confirmAll = true }) { Text("Confirm all") }
            })
        },
    ) { padding ->
        if (ui.loading) return@Scaffold
        if (ui.items.isEmpty()) {
            EmptyState(
                icon = Icons.Outlined.TaskAlt,
                title = "All caught up",
                message = "Transactions Hisaab isn't sure about wait here until you confirm them. They don't count in totals until then.",
                modifier = Modifier.padding(padding),
            )
            return@Scaffold
        }
        LazyColumn(Modifier.padding(padding).fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
            item {
                Text(
                    "Not counted in totals until confirmed. Tap one to fix its category or amount first.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                )
            }
            items(ui.items, key = { it.id }) { t ->
                CardSlice(first = true, last = true, modifier = Modifier.padding(bottom = 10.dp)) {
                    TransactionRow(
                        t,
                        ui.lookups,
                        onClick = { onOpen(t.id) },
                        trailingCaption = Dates.day(t.occurredAt.atZone(t.zoneId).toLocalDate(), ui.today),
                    )
                    Row(
                        Modifier.fillMaxWidth().padding(start = 70.dp, end = 16.dp, bottom = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (t.isPendingDuplicate) {
                            FilledTonalButton(onClick = { viewModel.merge(t.id) }) { Text("Merge") }
                            OutlinedButton(onClick = { viewModel.keepBoth(t.id) }) { Text("Keep both") }
                        } else {
                            FilledTonalButton(onClick = { viewModel.confirm(t.id) }) {
                                Text(if (t.type == TxnType.TRANSFER) "Yes, a transfer" else "Confirm")
                            }
                            OutlinedButton(onClick = { viewModel.ignore(t.id) }) { Text("Ignore") }
                        }
                    }
                }
            }
        }
    }
    if (confirmAll) {
        ConfirmDialog(
            title = "Confirm all ${ui.items.size}?",
            message = "They'll be counted in your totals as they are now.",
            confirmLabel = "Confirm all",
            onConfirm = viewModel::confirmAll,
            onDismiss = { confirmAll = false },
        )
    }
}
