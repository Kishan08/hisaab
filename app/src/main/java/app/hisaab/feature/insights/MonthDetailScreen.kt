package app.hisaab.feature.insights

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.hisaab.core.designsystem.component.HisaabTile
import app.hisaab.core.model.Money
import app.hisaab.core.model.Transaction
import app.hisaab.core.ui.Dates
import app.hisaab.core.ui.HisaabTopBar
import app.hisaab.core.ui.Lookups
import app.hisaab.core.ui.TransactionRow
import app.hisaab.core.ui.charts.BarChart
import app.hisaab.core.ui.charts.BarSeries
import app.hisaab.domain.analytics.AnalyticsSource
import app.hisaab.domain.analytics.CategorySpend
import app.hisaab.domain.analytics.Insight
import app.hisaab.domain.analytics.InsightGenerator
import app.hisaab.domain.analytics.MonthRange
import app.hisaab.domain.analytics.PeriodSummary
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import java.time.LocalDate
import java.time.YearMonth
import javax.inject.Inject

/** A category in the month with its change from the previous month (null when there's no previous month). */
data class MonthCategory(val spend: CategorySpend, val changeVsPreviousPct: Int?, val previous: Money?)

data class MonthDetailUiState(
    val loading: Boolean = true,
    val month: YearMonth = YearMonth.of(2000, 1),
    val currentMonth: YearMonth = YearMonth.of(2000, 1),
    val firstMonth: YearMonth? = null,
    val summary: PeriodSummary? = null,
    val averageDaily: Money? = null,
    val categories: List<MonthCategory> = emptyList(),
    val daily: List<Money> = emptyList(),
    val insights: List<Insight> = emptyList(),
    val transactions: List<Transaction> = emptyList(),
    val lookups: Lookups = Lookups(),
    val today: LocalDate = LocalDate.MIN,
)

@HiltViewModel
class MonthDetailViewModel @Inject constructor(
    savedState: SavedStateHandle,
    analytics: AnalyticsSource,
) : ViewModel() {
    private val month = MutableStateFlow(savedState.get<String>("month")?.let { runCatching { YearMonth.parse(it) }.getOrNull() })

    fun setMonth(m: YearMonth) {
        month.value = m
    }

    val state: StateFlow<MonthDetailUiState> = combine(analytics.snapshots, month) { snap, chosen ->
        val l = snap.ledger
        val m = (chosen ?: l.currentMonth).let { if (it.isAfter(l.currentMonth)) l.currentMonth else it }
        MonthDetailUiState(
            loading = false,
            month = m,
            currentMonth = l.currentMonth,
            firstMonth = l.firstMonth,
            summary = l.summary(m),
            averageDaily = l.averageDaily(m),
            categories = l.categorySpend(MonthRange.single(m)).map { s ->
                val st = l.categoryStats(s.categoryId, m)
                MonthCategory(s, st.changeVsPreviousPct, st.previousMonth)
            },
            daily = l.daily(m),
            insights = if (m == l.currentMonth) InsightGenerator.forCurrentMonth(l, snap::name) else InsightGenerator.forMonth(l, m, snap::name),
            transactions = snap.all.filter { it.attributedMonth == m },
            lookups = snap.lookups,
            today = l.today,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MonthDetailUiState())
}

@Composable
fun MonthDetailScreen(
    onBack: () -> Unit,
    onCategory: (id: Long, month: YearMonth) -> Unit,
    onOpenTransaction: (Long) -> Unit,
    onReport: (YearMonth) -> Unit,
    viewModel: MonthDetailViewModel = hiltViewModel(),
) {
    val ui by viewModel.state.collectAsStateWithLifecycle()
    Scaffold(
        topBar = { HisaabTopBar(if (ui.loading) "" else Dates.month(ui.month), onBack) },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        val s = ui.summary
        if (ui.loading || s == null) return@Scaffold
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
            item {
                HisaabTile(Modifier.fillMaxWidth()) {
                    if (ui.month == ui.currentMonth) {
                        Text("So far this month", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    StatRow({ Stat("Income", money(s.income), it) }, { Stat("Spent", money(s.netSpent), it, s.refunded.takeIf { r -> r.isPositive }?.let { r -> "after ${money(r)} refunds" }) })
                    StatRow(
                        { savedParts(s).let { (label, value, note) -> Stat(label, value, it, note) } },
                        { Stat("Per day", ui.averageDaily?.let(::money) ?: "–", it, countText(s.transactionCount)) },
                    )
                }
            }
            if (ui.month.isBefore(ui.currentMonth)) {
                item {
                    androidx.compose.material3.OutlinedButton(onClick = { onReport(ui.month) }, modifier = Modifier.fillMaxWidth()) {
                        Text("Monthly report for ${Dates.month(ui.month)}")
                    }
                }
            }
            if (ui.insights.isNotEmpty()) {
                item { ChartCard("Observations") { InsightList(ui.insights) { onCategory(it, ui.month) } } }
            }
            if (ui.categories.isNotEmpty()) {
                item {
                    ChartCard("Categories", subtitle = "Change is compared with the previous month") {
                        val max = ui.categories.first().spend.amount.minor.toFloat()
                        ui.categories.forEach { c ->
                            val id = c.spend.categoryId
                            CategoryAmountRow(
                                category = ui.lookups.category(id),
                                name = ui.lookups.category(id)?.name ?: "Uncategorised",
                                amount = c.spend.amount,
                                pct = c.spend.pct,
                                fraction = c.spend.amount.minor / max,
                                detail = listOfNotNull(
                                    countText(c.spend.count),
                                    if (ui.month == ui.currentMonth) null else changePhrase(c.changeVsPreviousPct, "last month"),
                                ).joinToString(" · "),
                                onClick = id?.let { cid -> { onCategory(cid, ui.month) } },
                            )
                        }
                    }
                }
            }
            if (ui.daily.any { it.isPositive }) item { DailyTile(ui) }
            item {
                Text(
                    if (ui.transactions.isEmpty()) "No transactions" else "Transactions (${ui.transactions.size})",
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
private fun DailyTile(ui: MonthDetailUiState) {
    var selected by rememberSaveable(ui.month) { mutableStateOf<Int?>(null) }
    val days = ui.daily
    ChartCard("Daily spending", subtitle = ui.averageDaily?.let { "Average ${money(it)} a day" }) {
        val sel = selected
        ChartCaption(
            if (sel != null && sel in days.indices) "${Dates.day(ui.month.atDay(sel + 1), ui.today)}: ${money(days[sel])}" else "Tap a day to see its total",
        )
        BarChart(
            labels = days.indices.map { (it + 1).toString() },
            values = days.map { listOf(it.minor) },
            series = listOf(BarSeries("Spending", MaterialTheme.colorScheme.tertiary)),
            description = "Daily spending: " + days.withIndex().filter { it.value.isPositive }.joinToString { "day ${it.index + 1} ${money(it.value)}" },
            selected = selected,
            onSelect = { selected = it },
            averageLine = ui.averageDaily?.minor,
            labelEvery = 5,
            height = 150.dp,
        )
    }
}
