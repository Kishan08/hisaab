package app.hisaab.feature.budgets

import androidx.compose.runtime.CompositionLocalProvider
import app.hisaab.core.designsystem.component.LocalOnTile
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.hisaab.core.designsystem.component.AddFab
import app.hisaab.core.designsystem.component.FigureText
import app.hisaab.core.designsystem.component.HisaabTextField
import app.hisaab.core.designsystem.component.HisaabTile
import app.hisaab.core.designsystem.component.cardItems
import app.hisaab.core.model.Category
import app.hisaab.core.model.CategoryKind
import app.hisaab.core.model.Money
import app.hisaab.core.model.MoneyFormat
import app.hisaab.core.model.TxnType
import app.hisaab.core.ui.CategoryBadge
import app.hisaab.core.ui.HisaabTopBar
import app.hisaab.core.ui.Lookups
import app.hisaab.core.ui.PickerItem
import app.hisaab.core.ui.PickerSection
import app.hisaab.core.ui.PickerSheet
import app.hisaab.core.ui.SectionLabel
import app.hisaab.data.repository.BudgetRepository
import app.hisaab.domain.analytics.AnalyticsSource
import app.hisaab.domain.analytics.SpendStats
import app.hisaab.domain.budgets.BudgetCalculator
import app.hisaab.domain.budgets.BudgetStatus
import app.hisaab.domain.repository.TransactionRepository
import app.hisaab.feature.insights.money
import app.hisaab.notifications.BudgetAlerts
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class BudgetsUiState(
    val loading: Boolean = true,
    val overall: BudgetStatus? = null,
    val categories: List<BudgetStatus> = emptyList(),
    /** Top-level expense categories that can still get a budget. */
    val available: List<Category> = emptyList(),
    /** Usual month per category (null key: all spending), as a hint when choosing a limit. */
    val averages: Map<Long?, Money> = emptyMap(),
    val unconfirmed: Int = 0,
    val lookups: Lookups = Lookups(),
) {
    /** How much the category limits add up to beyond the overall one; null when they fit. */
    val overAllocated: Money?
        get() = overall?.let { o -> (Money(categories.sumOf { it.budget.limit.minor }) - o.budget.limit).takeIf { it.isPositive } }

    fun status(categoryId: Long?): BudgetStatus? = if (categoryId == null) overall else categories.firstOrNull { it.budget.categoryId == categoryId }
}

@HiltViewModel
class BudgetsViewModel @Inject constructor(
    analytics: AnalyticsSource,
    transactions: TransactionRepository,
    private val budgets: BudgetRepository,
    private val alerts: BudgetAlerts,
) : ViewModel() {
    val state: StateFlow<BudgetsUiState> = combine(
        analytics.snapshots,
        budgets.observeAll(),
        transactions.observeUnverifiedCount(),
    ) { snap, all, unconfirmed ->
        val l = snap.ledger
        val (overall, categories) = BudgetCalculator.statuses(l, all).partition { it.budget.categoryId == null }
        val taken = all.mapNotNull { it.categoryId }.toSet()
        val roots = snap.lookups.categories.values.filter { it.kind == CategoryKind.EXPENSE && it.parentId == null }
        fun usual(s: SpendStats) = (s.rolling3 ?: s.average)?.takeIf { it.isPositive }
        BudgetsUiState(
            loading = false,
            overall = overall.firstOrNull(),
            categories = categories,
            available = roots.filter { !it.isInvestment && !it.isArchived && it.id !in taken }.sortedBy { it.sortOrder },
            averages = buildMap {
                usual(l.totalStats(l.currentMonth))?.let { put(null, it) }
                roots.forEach { c -> usual(l.categoryStats(c.id, l.currentMonth))?.let { put(c.id, it) } }
            },
            unconfirmed = unconfirmed,
            lookups = snap.lookups,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), BudgetsUiState())

    /** The screen shows straight away where a new limit stands, so it isn't announced as well. */
    fun save(categoryId: Long?, limit: Money) = viewModelScope.launch {
        val old = state.value.status(categoryId)
        budgets.set(categoryId, limit)
        old?.let { alerts.clear(it.budget.id) }
        alerts.check(notify = false)
    }

    fun remove(status: BudgetStatus) = viewModelScope.launch {
        budgets.remove(status.budget.id)
        alerts.clear(status.budget.id)
    }
}

/** Stands for the overall budget in saved state, where null means no sheet is open. Category ids start at 1. */
private const val OVERALL = 0L

@Composable
fun BudgetsScreen(onBack: () -> Unit, viewModel: BudgetsViewModel = hiltViewModel()) {
    val ui by viewModel.state.collectAsStateWithLifecycle()
    var editing by rememberSaveable { mutableStateOf<Long?>(null) }
    var picking by rememberSaveable { mutableStateOf(false) }
    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = { HisaabTopBar("Budgets", onBack) },
        floatingActionButton = { if (ui.available.isNotEmpty()) AddFab("Category budget", onClick = { picking = true }) },
    ) { padding ->
        if (ui.loading) return@Scaffold
        LazyColumn(Modifier.padding(padding).fillMaxSize(), contentPadding = PaddingValues(top = 8.dp, bottom = 96.dp)) {
            item(key = "overall") {
                HisaabTile(Modifier.fillMaxWidth().padding(horizontal = 16.dp), onClick = { editing = OVERALL }) {
                    Text("All spending", style = MaterialTheme.typography.titleMedium)
                    val o = ui.overall
                    if (o == null) {
                        Text(
                            "Set one limit for the whole month. Tap to choose an amount.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        FigureText(leftText(o), MaterialTheme.typography.headlineSmall)
                        o.perDay?.let { Text("About ${money(it)} a day", style = MaterialTheme.typography.bodyMedium) }
                        BudgetProgress(o)
                    }
                }
            }
            if (ui.categories.isNotEmpty()) {
                item(key = "label") { SectionLabel("Categories", Modifier.padding(start = 20.dp, top = 16.dp, bottom = 4.dp)) }
                cardItems(ui.categories, key = { it.budget.id }) { s -> CategoryBudgetRow(s, ui.lookups) { editing = s.budget.categoryId } }
            }
            item(key = "notes") {
                val notes = listOfNotNull(
                    ui.overAllocated?.let { "Your category budgets add up to ${money(it)} more than your limit for all spending." },
                    ui.unconfirmed.takeIf { it > 0 }?.let { "$it ${if (it == 1) "transaction" else "transactions"} to confirm, not counted yet." },
                    "Budgets start again on the 1st. Transfers and investments don't count, and refunds are taken off.",
                )
                Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    notes.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
        }
    }
    if (picking) {
        PickerSheet(
            title = "Budget for",
            sections = listOf(PickerSection(null, ui.available.map { PickerItem(it.id, it.name, it.icon, it.color) })),
            selectedId = null,
            onPick = { picking = false; editing = it },
            onDismiss = { picking = false },
        )
    }
    val key = editing
    if (key != null && !ui.loading) {
        val categoryId = key.takeIf { it != OVERALL }
        val status = ui.status(categoryId)
        BudgetSheet(
            title = if (categoryId == null) "All spending" else ui.lookups.category(categoryId)?.name ?: "Category",
            current = status?.budget?.limit,
            average = ui.averages[categoryId],
            onSave = { viewModel.save(categoryId, it); editing = null },
            onRemove = status?.let { s -> { viewModel.remove(s); editing = null } },
            onDismiss = { editing = null },
        )
    }
}

@Composable
private fun CategoryBudgetRow(status: BudgetStatus, lookups: Lookups, onClick: () -> Unit) {
    val category = lookups.category(status.budget.categoryId)
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        CategoryBadge(category, TxnType.EXPENSE)
        Column(Modifier.weight(1f)) {
            Text(category?.name ?: "Category", style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (status.left.isPositive) Text(leftText(status), style = MaterialTheme.typography.bodyMedium)
            BudgetProgress(status)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BudgetSheet(title: String, current: Money?, average: Money?, onSave: (Money) -> Unit, onRemove: (() -> Unit)?, onDismiss: () -> Unit) {
    var text by rememberSaveable { mutableStateOf(current?.let { MoneyFormat.format(it, showSymbol = false).replace(",", "") }.orEmpty()) }
    var showError by rememberSaveable { mutableStateOf(false) }
    val amount = MoneyFormat.parse(text)?.takeIf { it.isPositive }
    val save = { if (amount != null) onSave(amount) else showError = true }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("$title budget", style = MaterialTheme.typography.titleLarge)
            val hint = if (showError && amount == null) "Enter an amount more than zero" else average?.let { "You usually spend about ${money(it)} a month" }
            // The sheet is as light as a tile, so the field needs the darker fill.
            CompositionLocalProvider(LocalOnTile provides true) {
                HisaabTextField(
                    value = text,
                    onValueChange = { text = it.take(12) },
                    label = { Text("Limit for each month") },
                    prefix = { Text("₹") },
                    supportingText = hint?.let { { Text(it) } },
                    isError = showError && amount == null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { save() }),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (onRemove != null) TextButton(onClick = onRemove) { Text("Remove", color = MaterialTheme.colorScheme.error) }
                Spacer(Modifier.weight(1f))
                Button(onClick = save) { Text("Save") }
            }
        }
    }
}
