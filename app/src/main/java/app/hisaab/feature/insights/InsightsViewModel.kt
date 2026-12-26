package app.hisaab.feature.insights

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.hisaab.core.model.Money
import app.hisaab.core.ui.Lookups
import app.hisaab.domain.analytics.AnalyticsSource
import app.hisaab.domain.analytics.CategorySpend
import app.hisaab.domain.analytics.GroupSpend
import app.hisaab.domain.analytics.MethodSpend
import app.hisaab.domain.analytics.MonthRange
import app.hisaab.domain.analytics.PeriodSummary
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import java.time.YearMonth
import javax.inject.Inject

enum class InsightsPeriod(val label: String) {
    THIS_MONTH("This month"),
    LAST_MONTH("Last month"),
    LAST_3("3 months"),
    LAST_6("6 months"),
    LAST_12("12 months"),
    THIS_YEAR("This year"),
    ;

    fun range(current: YearMonth): MonthRange = when (this) {
        THIS_MONTH -> MonthRange.single(current)
        LAST_MONTH -> MonthRange.single(current.minusMonths(1))
        LAST_3 -> MonthRange.lastN(3, current)
        LAST_6 -> MonthRange.lastN(6, current)
        LAST_12 -> MonthRange.lastN(12, current)
        THIS_YEAR -> MonthRange(YearMonth.of(current.year, 1), current)
    }
}

data class InsightsControls(
    val period: InsightsPeriod = InsightsPeriod.THIS_MONTH,
    val historyMonths: Int = 6,
    /** Null means the current month. */
    val dailyMonth: YearMonth? = null,
)

/** Category comparison: top categories per month plus everything else as "Other". */
data class CategoryComparison(val categoryIds: List<Long?>, val perMonth: List<List<Money>>, val other: List<Money>)

data class InsightsUiState(
    val loading: Boolean = true,
    val hasData: Boolean = false,
    val controls: InsightsControls = InsightsControls(),
    val currentMonth: YearMonth = YearMonth.of(2000, 1),
    val firstMonth: YearMonth? = null,
    val range: MonthRange = MonthRange.single(YearMonth.of(2000, 1)),
    val summary: PeriodSummary? = null,
    val averageDaily: Money? = null,
    val categories: List<CategorySpend> = emptyList(),
    val methods: List<MethodSpend> = emptyList(),
    /** Empty when no spending in the period is in a group (the card is then hidden). */
    val groups: List<GroupSpend> = emptyList(),
    val history: List<PeriodSummary> = emptyList(),
    val historyAverage: Money? = null,
    val comparison: CategoryComparison = CategoryComparison(emptyList(), emptyList(), emptyList()),
    val today: java.time.LocalDate = java.time.LocalDate.MIN,
    val dailyMonth: YearMonth = YearMonth.of(2000, 1),
    val daily: List<Money> = emptyList(),
    val dailyAverage: Money? = null,
    val lookups: Lookups = Lookups(),
)

@HiltViewModel
class InsightsViewModel @Inject constructor(analytics: AnalyticsSource) : ViewModel() {
    private val controls = MutableStateFlow(InsightsControls())

    fun setPeriod(p: InsightsPeriod) = controls.update { it.copy(period = p) }
    fun setHistoryMonths(n: Int) = controls.update { it.copy(historyMonths = n) }
    fun setDailyMonth(m: YearMonth) = controls.update { it.copy(dailyMonth = m) }

    val state: StateFlow<InsightsUiState> = combine(analytics.snapshots, controls) { snap, c ->
        val l = snap.ledger
        val current = l.currentMonth
        val range = c.period.range(current)
        val summary = l.summary(range)
        val days = range.months.sumOf { l.daysCounted(it) }
        val historyRange = l.recentMonths(c.historyMonths)
        val history = l.monthly(historyRange)
        // Average of completed months shown in the chart (the current month isn't over).
        val completed = history.filter { it.range.from in l.completedMonths }
        val top = l.categorySpend(historyRange).take(TOP_CATEGORIES).map { it.categoryId }
        val byCat = l.categoryByMonth(historyRange, top)
        val perMonth = historyRange.months.indices.map { i -> top.map { id -> byCat.getValue(id)[i] } }
        val other = history.mapIndexed { i, s -> (s.netSpent - Money(perMonth[i].sumOf { it.minor })).let { if (it.isNegative) Money.ZERO else it } }
        val dailyMonth = (c.dailyMonth ?: current).let { if (it.isAfter(current)) current else it }
        InsightsUiState(
            loading = false,
            hasData = l.hasData,
            controls = c,
            currentMonth = current,
            firstMonth = l.firstMonth,
            range = range,
            summary = summary,
            averageDaily = if (days > 0) Money(app.hisaab.domain.analytics.IntMath.divRound(summary.netSpent.minor, days.toLong())) else null,
            categories = l.categorySpend(range),
            methods = l.paymentMethods(range),
            groups = l.groups(range).takeIf { list -> list.any { it.groupId != null } }.orEmpty(),
            history = history,
            historyAverage = completed.takeIf { it.isNotEmpty() }?.let { cs ->
                Money(app.hisaab.domain.analytics.IntMath.divRound(cs.sumOf { it.netSpent.minor }, cs.size.toLong()))
            },
            comparison = CategoryComparison(top, perMonth, other),
            today = l.today,
            dailyMonth = dailyMonth,
            daily = l.daily(dailyMonth),
            dailyAverage = l.averageDaily(dailyMonth),
            lookups = snap.lookups,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), InsightsUiState())

    companion object {
        const val TOP_CATEGORIES = 4
        val HISTORY_OPTIONS = listOf(6, 12, 24)
    }
}
