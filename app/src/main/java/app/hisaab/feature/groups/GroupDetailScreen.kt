package app.hisaab.feature.groups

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
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.hisaab.core.designsystem.component.HisaabTile
import app.hisaab.core.designsystem.theme.HisaabThemeExt
import app.hisaab.core.model.Transaction
import app.hisaab.core.model.TxnGroup
import app.hisaab.core.ui.Dates
import app.hisaab.core.ui.HisaabTopBar
import app.hisaab.core.ui.Lookups
import app.hisaab.core.ui.SectionLabel
import app.hisaab.core.ui.TransactionRow
import app.hisaab.core.ui.label
import app.hisaab.domain.groups.GroupSummary
import app.hisaab.domain.repository.AccountRepository
import app.hisaab.domain.repository.CategoryRepository
import app.hisaab.domain.repository.TransactionRepository
import app.hisaab.domain.repository.TxnGroupRepository
import app.hisaab.core.ui.charts.ShareBar
import app.hisaab.feature.insights.CategoryAmountRow
import app.hisaab.feature.insights.ChartCard
import app.hisaab.feature.insights.Stat
import app.hisaab.feature.insights.StatRow
import app.hisaab.feature.insights.countText
import app.hisaab.feature.insights.money
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth
import javax.inject.Inject

data class GroupDetailUiState(
    val loading: Boolean = true,
    /** Null once loaded means the group was deleted. */
    val group: TxnGroup? = null,
    /** Set when opened from a month (Insights): the page can show just that month or the whole group. */
    val month: YearMonth? = null,
    val monthOnly: Boolean = false,
    val summary: GroupSummary? = null,
    /** Members in scope, newest first. */
    val items: List<Transaction> = emptyList(),
    val lookups: Lookups = Lookups(),
    val today: LocalDate = LocalDate.MIN,
)

@HiltViewModel
class GroupDetailViewModel @Inject constructor(
    savedState: SavedStateHandle,
    groups: TxnGroupRepository,
    transactions: TransactionRepository,
    categories: CategoryRepository,
    accounts: AccountRepository,
    private val clock: Clock,
) : ViewModel() {
    val groupId: Long = savedState.get<Long>("id") ?: 0L
    private val month: YearMonth? = savedState.get<String>("month")?.takeIf { it.isNotEmpty() }?.let(YearMonth::parse)
    private val monthOnly = MutableStateFlow(month != null)

    fun setMonthOnly(v: Boolean) {
        monthOnly.value = v && month != null
    }

    val state: StateFlow<GroupDetailUiState> = combine(
        groups.observeAll(),
        transactions.observeAll(),
        categories.observeAll(),
        accounts.observeAll(includeArchived = true),
        monthOnly,
    ) { gs, all, cats, accts, only ->
        val today = LocalDate.now(clock)
        val group = gs.firstOrNull { it.id == groupId }
        val scope = if (only) month else null
        val members = all.filter { it.groupId == groupId }
        GroupDetailUiState(
            loading = false,
            group = group,
            month = month,
            monthOnly = only,
            summary = GroupSummary.of(members, cats, today, scope),
            items = members.filter { scope == null || it.attributedMonth == scope },
            lookups = Lookups.of(cats, accts),
            today = today,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), GroupDetailUiState())
}

@Composable
fun GroupDetailScreen(
    onBack: () -> Unit,
    onEdit: (Long) -> Unit,
    onAdd: (Long) -> Unit,
    onOpenTransaction: (Long) -> Unit,
    viewModel: GroupDetailViewModel = hiltViewModel(),
) {
    val ui by viewModel.state.collectAsStateWithLifecycle()
    val group = ui.group
    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = {
            HisaabTopBar(
                title = group?.name ?: "Group",
                onBack = onBack,
                actions = {
                    if (group != null) IconButton(onClick = { onEdit(group.id) }) { Icon(Icons.Outlined.Edit, contentDescription = "Edit group") }
                },
            )
        },
        floatingActionButton = {
            if (group != null && !group.isArchived) {
                ExtendedFloatingActionButton(
                    onClick = { onAdd(group.id) },
                    icon = { Icon(Icons.Rounded.Add, contentDescription = null) },
                    text = { Text("Add to this group") },
                )
            }
        },
    ) { padding ->
        if (ui.loading) return@Scaffold
        if (group == null) {
            Text("This group was deleted.", Modifier.padding(padding).padding(20.dp))
            return@Scaffold
        }
        val s = ui.summary ?: return@Scaffold
        LazyColumn(Modifier.padding(padding).fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp)) {
            item(key = "summary") {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    val month = ui.month
                    if (month != null) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = ui.monthOnly, onClick = { viewModel.setMonthOnly(true) }, label = { Text(Dates.month(month)) })
                            FilterChip(selected = !ui.monthOnly, onClick = { viewModel.setMonthOnly(false) }, label = { Text("Whole group") })
                        }
                    }
                    SummaryTile(group, s)
                    if (s.likelyBillPayments.isNotEmpty()) BillWarning(s)
                    if (s.categories.isNotEmpty()) CategoriesCard(s, ui.lookups)
                    if (s.methods.isNotEmpty()) MethodsCard(s)
                    if (ui.items.isNotEmpty()) SectionLabel("Transactions", Modifier.padding(top = 8.dp))
                }
            }
            if (ui.items.isEmpty()) {
                item(key = "empty") {
                    Text(
                        "Nothing in this group yet. Pick it when adding a transaction, or tap Add to this group.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 20.dp),
                    )
                }
            }
            items(ui.items, key = { it.id }) { t ->
                TransactionRow(
                    t, ui.lookups, onClick = { onOpenTransaction(t.id) },
                    trailingCaption = Dates.day(t.occurredAt.atZone(t.zoneId).toLocalDate(), ui.today),
                )
            }
        }
    }
}

@Composable
private fun SummaryTile(group: TxnGroup, s: GroupSummary) {
    HisaabTile(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            GroupBadge(group, size = 44)
            Column(Modifier.weight(1f)) {
                Text(group.name + if (group.isArchived) " (archived)" else "", style = MaterialTheme.typography.titleMedium)
                val span = listOfNotNull(s.firstDate, s.lastDate).distinct().joinToString(" – ") { Dates.day(it, LocalDate.MIN) }
                if (span.isNotEmpty()) {
                    Text(span, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        StatRow(
            { Stat("Spent", money(s.netSpent), it, if (s.refunded.isPositive) "after ${money(s.refunded)} refunds" else null) },
            { Stat("Items", s.itemCount.toString(), it, if (s.expenseCount > 0) "${s.expenseCount} spends" else null) },
        )
        if (s.paid.isPositive) {
            val diff = s.paidMinusSpent
            StatRow(
                { Stat("Paid", money(s.paid), it, "transfers in this group") },
                {
                    Stat(
                        label = if (diff.isNegative) "Still to pay" else if (diff.isPositive) "Paid extra" else "Settled",
                        value = money(if (diff.isNegative) -diff else diff),
                        modifier = it,
                    )
                },
            )
        }
        if (s.unconfirmedCount > 0) {
            Text(
                "${countText(s.unconfirmedCount)} still need confirming and aren't in these totals.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun BillWarning(s: GroupSummary) {
    val tone = HisaabThemeExt.colors.warningTone
    HisaabTile(Modifier.fillMaxWidth(), containerColor = tone.container, contentColor = tone.content) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(Icons.Outlined.WarningAmber, contentDescription = null)
            Text(
                if (s.likelyBillPayments.size == 1) {
                    "${money(s.likelyBillPayments.first().amount)} looks like the card bill payment. It's saved as an expense, " +
                        "so it's counted on top of the card spends. Edit it and make it a transfer to the card account."
                } else {
                    "${s.likelyBillPayments.size} expenses look like card bill payments. Saved as expenses, they're counted " +
                        "on top of the card spends. Edit them and make them transfers to the card account."
                },
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun CategoriesCard(s: GroupSummary, lookups: Lookups) {
    val max = s.categories.first().amount.minor.toFloat()
    ChartCard("By category") {
        s.categories.forEach { c ->
            CategoryAmountRow(
                category = lookups.category(c.categoryId),
                name = lookups.category(c.categoryId)?.name ?: "Uncategorised",
                amount = c.amount,
                pct = c.pct,
                fraction = c.amount.minor / max,
                detail = countText(c.count),
                onClick = null,
            )
        }
    }
}

@Composable
private fun MethodsCard(s: GroupSummary) {
    val max = s.methods.first().amount.minor.toFloat()
    val color = MaterialTheme.colorScheme.primary
    ChartCard("By payment method") {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            s.methods.forEach { m ->
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row {
                        Text(m.method.label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                        Text(money(m.amount), style = MaterialTheme.typography.bodyLarge)
                    }
                    ShareBar(m.amount.minor / max, color)
                    Text("${m.pct}% · ${countText(m.count)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
