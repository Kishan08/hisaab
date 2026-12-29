package app.hisaab.feature.insights

import app.hisaab.data.repository.BudgetRepository
import app.hisaab.domain.budgets.BudgetCalculator
import app.hisaab.domain.budgets.BudgetStatus
import app.hisaab.feature.budgets.BudgetProgress
import app.hisaab.feature.budgets.leftText
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.hisaab.core.designsystem.component.FigureText
import app.hisaab.core.designsystem.component.HisaabTile
import app.hisaab.core.designsystem.component.IconBadge
import app.hisaab.core.designsystem.theme.AmountLarge
import app.hisaab.core.model.Category
import app.hisaab.core.model.Transaction
import app.hisaab.core.model.within
import app.hisaab.core.ui.AppIcons
import app.hisaab.core.ui.Dates
import app.hisaab.core.ui.HisaabTopBar
import app.hisaab.core.ui.Lookups
import app.hisaab.core.ui.TransactionRow
import app.hisaab.core.ui.charts.BarChart
import app.hisaab.core.ui.charts.BarSeries
import app.hisaab.core.ui.tonePair
import app.hisaab.domain.analytics.AnalyticsSource
import app.hisaab.domain.analytics.SpendStats
import app.hisaab.domain.transactions.TransactionQuery
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import java.time.YearMonth
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

data class CategoryDetailUiState(
    val loading: Boolean = true,
    val category: Category? = null,
    val month: YearMonth = YearMonth.of(2000, 1),
    val currentMonth: YearMonth = YearMonth.of(2000, 1),
    val firstMonth: YearMonth? = null,
    val stats: SpendStats? = null,
    val transactions: List<Transaction> = emptyList(),
    val lookups: Lookups = Lookups(),
    val today: LocalDate = LocalDate.MIN,
    /** This month only: old limits aren't kept. */
    val budget: BudgetStatus? = null,
)

@HiltViewModel
class CategoryDetailViewModel @Inject constructor(
    savedState: SavedStateHandle,
    analytics: AnalyticsSource,
    budgets: BudgetRepository,
) : ViewModel() {
    private val id: Long = savedState.get<Long>("id") ?: 0L
    private val month = MutableStateFlow(savedState.get<String>("month")?.let { runCatching { YearMonth.parse(it) }.getOrNull() })

    fun setMonth(m: YearMonth) {
        month.value = m
    }

    val state: StateFlow<CategoryDetailUiState> = combine(analytics.snapshots, month, budgets.observeAll()) { snap, chosen, limits ->
        val l = snap.ledger
        val m = (chosen ?: l.currentMonth).let { if (it.isAfter(l.currentMonth)) l.currentMonth else it }
        val ids = TransactionQuery.expandCategories(setOf(id), snap.lookups.categories.values.toList())
            .let { if (l.isRoot(id)) it else setOf(id) }
        CategoryDetailUiState(
            loading = false,
            category = snap.lookups.category(id),
            month = m,
            currentMonth = l.currentMonth,
            firstMonth = l.firstMonth,
            stats = l.categoryStats(id, m),
            transactions = snap.all.filter { it.attributedMonth == m }.mapNotNull { it.within(ids) },
            lookups = snap.lookups,
            today = l.today,
            budget = if (m == l.currentMonth) BudgetCalculator.statuses(l, limits.filter { it.categoryId == id }).firstOrNull() else null,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), CategoryDetailUiState())
}

@Composable
fun CategoryDetailScreen(
    onBack: () -> Unit,
    onOpenTransaction: (Long) -> Unit,
    viewModel: CategoryDetailViewModel = hiltViewModel(),
) {
    val ui by viewModel.state.collectAsStateWithLifecycle()
    Scaffold(
        topBar = { HisaabTopBar(ui.category?.name ?: "Category", onBack) },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        val st = ui.stats
        if (ui.loading || st == null) return@Scaffold
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp, 0.dp, 16.dp, 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                MonthSwitcher(
                    ui.month,
                    canPrev = ui.firstMonth?.let { ui.month.isAfter(it) } ?: false,
                    canNext = ui.month.isBefore(ui.currentMonth),
                    onChange = viewModel::setMonth,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            item { HeaderTile(ui, st) }
            item { HistoryTile(st, ui.category) }
            item { StatsTile(st) }
            item {
                Text(
                    if (ui.transactions.isEmpty()) "No transactions in ${Dates.month(ui.month)}" else "Transactions in ${Dates.month(ui.month)}",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(top = 8.dp, start = 4.dp),
                )
            }
            items(ui.transactions, key = { it.id }) { t ->
                HisaabTile(Modifier.fillMaxWidth(), contentPadding = PaddingValues(vertical = 2.dp)) {
                    TransactionRow(t, ui.lookups, onClick = { onOpenTransaction(t.id) }, trailingCaption = Dates.day(t.occurredAt.atZone(t.zoneId).toLocalDate(), ui.today))
                }
            }
        }
    }
}

@Composable
private fun HeaderTile(ui: CategoryDetailUiState, st: SpendStats) {
    val tone = tonePair(ui.category?.color)
    HisaabTile(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            IconBadge(AppIcons.forKey(ui.category?.icon), tone.container, tone.content, size = 48)
            Column {
                Text(
                    if (st.isPartial) "${Dates.month(st.month)} so far" else Dates.month(st.month),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FigureText(money(st.amount), AmountLarge)
                Text(countText(st.count), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        ui.budget?.let {
            Text("Budget: ${leftText(it)}", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 12.dp))
            BudgetProgress(it)
        }
        val lines = comparisonLines(st)
        if (lines.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(Modifier.height(8.dp))
            lines.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 2.dp)) }
        }
    }
}

/** Plain-language comparisons. A partial month is compared with the average scaled to the same number of days. */
fun comparisonLines(st: SpendStats): List<String> = buildList {
    val avg = st.comparableAverage
    if (avg == null) {
        add("No full months of history before this one yet, so there's nothing to compare with.")
        return@buildList
    }
    if (st.isPartial) {
        add(
            "By day ${st.daysElapsed}, you usually spend about ${money(avg)}. " +
                (changePhrase(st.changeVsAveragePct, "usual")?.let { "This month is $it." } ?: ""),
        )
    } else {
        add("Average month: ${money(avg)}" + (changePhrase(st.changeVsAveragePct, "average")?.let { ". This month was $it." } ?: "."))
        st.previousMonth?.let { p ->
            add("Previous month: ${money(p)}" + (changePhrase(st.changeVsPreviousPct, "the month before")?.let { ". This month was $it." } ?: "."))
        }
    }
    if (st.baselineMonths < 3) add("Based on ${st.baselineMonths} full month${if (st.baselineMonths == 1) "" else "s"} of history, so treat it as a rough guide.")
}

@Composable
private fun HistoryTile(st: SpendStats, category: Category?) {
    if (st.history.isEmpty()) return
    var selected by rememberSaveable(st.month) { mutableStateOf<Int?>(null) }
    val months = st.history.map { it.month }
    ChartCard("Last ${months.size} month${if (months.size == 1) "" else "s"}", subtitle = st.average?.let { "Dashed line: average ${money(it)}" }) {
        val sel = selected?.let(st.history::getOrNull)
        ChartCaption(sel?.let { "${Dates.month(it.month)}: ${money(it.amount)}" } ?: "Tap a month to see its total")
        BarChart(
            labels = monthLabels(months),
            values = st.history.map { listOf(it.amount.minor) },
            series = listOf(BarSeries(category?.name ?: "Spending", categoryColor(category))),
            description = "Monthly spending: " + st.history.joinToString { "${Dates.month(it.month)} ${money(it.amount)}" },
            selected = selected,
            onSelect = { selected = it },
            partialIndex = if (st.isPartial) months.lastIndex else null,
            averageLine = st.average?.minor,
            labelEvery = labelEvery(months.size),
            height = 160.dp,
        )
    }
}

@Composable
private fun StatsTile(st: SpendStats) {
    if (st.baselineMonths == 0) return
    fun opt(m: app.hisaab.core.model.Money?, need: Int) = m?.let(::money) ?: "Needs $need months"
    ChartCard("History", subtitle = "Full months before ${Dates.month(st.month)}") {
        StatRow(
            { Stat("Average (${st.baselineMonths} mo)", st.average?.let(::money) ?: "–", it) },
            { Stat("Per month", st.txnsPerMonthTenths?.let { t -> "${t / 10}.${t % 10} transactions" } ?: "–", it) },
        )
        StatRow(
            { Stat("3-month average", opt(st.rolling3, 3), it) },
            { Stat("6-month average", opt(st.rolling6, 6), it) },
        )
        StatRow(
            { Stat("12-month average", opt(st.rolling12, 12), it) },
            { Spacer(it) },
        )
        StatRow(
            { Stat("Highest", st.highest?.let { h -> money(h.amount) } ?: "–", it, st.highest?.let { h -> Dates.month(h.month) }) },
            { Stat("Lowest", st.lowest?.let { l -> money(l.amount) } ?: "–", it, st.lowest?.let { l -> Dates.month(l.month) }) },
        )
    }
}
