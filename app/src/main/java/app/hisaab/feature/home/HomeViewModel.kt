package app.hisaab.feature.home

import app.hisaab.data.repository.BudgetRepository
import app.hisaab.domain.budgets.BudgetCalculator
import app.hisaab.domain.budgets.BudgetStatus
import app.hisaab.core.model.RecurringRule
import app.hisaab.data.repository.RecurringRepository
import app.hisaab.domain.recurring.RecurringSchedule
import java.time.ZoneId
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.hisaab.core.model.Money
import app.hisaab.core.model.Transaction
import app.hisaab.core.ui.Lookups
import app.hisaab.domain.analytics.AnalyticsSource
import app.hisaab.domain.analytics.CategorySpend
import app.hisaab.domain.analytics.Insight
import app.hisaab.domain.analytics.InsightGenerator
import app.hisaab.domain.analytics.MonthRange
import app.hisaab.domain.analytics.PeriodSummary
import app.hisaab.domain.repository.TransactionRepository
import app.hisaab.data.repository.ReminderRepository
import app.hisaab.domain.reminders.IncomeReminderPolicy
import app.hisaab.schedule.IncomeReminderActions
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.time.Clock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale
import javax.inject.Inject

enum class TrendMode { MONTHLY, YEARLY }

data class TrendBar(val label: String, val amount: Money, val month: YearMonth?, val partial: Boolean)

/** A recurring entry that will be logged soon. */
data class Upcoming(val rule: RecurringRule, val amount: Money, val date: LocalDate)

data class HomeUiState(
    val loading: Boolean = true,
    val today: LocalDate = LocalDate.MIN,
    val month: YearMonth = YearMonth.of(2000, 1),
    val summary: PeriodSummary? = null,
    /** Spending last month up to the same day; null when there are no records for last month. */
    val lastMonthSoFar: Money? = null,
    val lastMonth: PeriodSummary? = null,
    /** Running total per day, up to today. */
    val pace: List<Long> = emptyList(),
    /** Running total for each day of last month; empty when there are no records for it. */
    val lastPace: List<Long> = emptyList(),
    val upcoming: List<Upcoming> = emptyList(),
    val budgets: List<BudgetStatus> = emptyList(),
    val breakdown: List<CategorySpend> = emptyList(),
    val trendMode: TrendMode = TrendMode.MONTHLY,
    val trend: List<TrendBar> = emptyList(),
    val insights: List<Insight> = emptyList(),
    val recent: List<Transaction> = emptyList(),
    val lookups: Lookups = Lookups(),
    val unverifiedCount: Int = 0,
    /** The "add your income" card: no income this month, not dismissed and not snoozed. */
    val showIncomeCard: Boolean = false,
)

@HiltViewModel
class HomeViewModel @Inject constructor(
    analytics: AnalyticsSource,
    transactions: TransactionRepository,
    reminders: ReminderRepository,
    recurring: RecurringRepository,
    budgets: BudgetRepository,
    private val incomeActions: IncomeReminderActions,
    private val clock: Clock,
) : ViewModel() {
    private val trendMode = MutableStateFlow(TrendMode.MONTHLY)

    fun setTrendMode(mode: TrendMode) {
        trendMode.value = mode
    }

    fun snoozeIncome() {
        val m = state.value.month
        viewModelScope.launch { incomeActions.snooze(m) }
    }

    fun dismissIncome() {
        val m = state.value.month
        viewModelScope.launch { incomeActions.dismiss(m) }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private val reminder = analytics.snapshots.map { it.ledger.currentMonth }.distinctUntilChanged().flatMapLatest { reminders.observe(it) }

    val state: StateFlow<HomeUiState> = combine(
        analytics.snapshots,
        transactions.observeUnverifiedCount(),
        trendMode,
        reminder,
        // One flow for both: combine takes at most five.
        combine(recurring.observeRules(), budgets.observeAll(), ::Pair),
    ) { snap, unverified, mode, reminderState, (rules, limits) ->
        val l = snap.ledger
        val month = l.currentMonth
        val last = l.lastCompletedMonth
        val hasLastMonth = l.firstMonth?.let { !it.isAfter(last) } == true
        val trend = when (mode) {
            TrendMode.MONTHLY -> l.monthly(l.recentMonths(MONTHS)).map { s ->
                val m = s.range.from
                TrendBar(m.month.getDisplayName(TextStyle.SHORT, Locale.ENGLISH), s.netSpent, m, m == month)
            }
            TrendMode.YEARLY -> l.yearly().map { (y, s) -> TrendBar(y.toString(), s.netSpent, null, y == month.year) }
        }
        HomeUiState(
            loading = false,
            today = l.today,
            month = month,
            summary = l.summary(month),
            lastMonthSoFar = if (hasLastMonth) l.samePointLastMonth() else null,
            lastMonth = if (hasLastMonth) l.summary(last) else null,
            pace = runningTotal(l.daily(month).take(l.today.dayOfMonth)),
            lastPace = if (hasLastMonth) runningTotal(l.daily(last)) else emptyList(),
            upcoming = upcoming(rules, l.today, clock.zone),
            budgets = BudgetCalculator.statuses(l, limits),
            breakdown = l.categorySpend(MonthRange.single(month)),
            trendMode = mode,
            trend = trend,
            insights = InsightGenerator.forCurrentMonth(l, snap::name),
            recent = snap.all.take(RECENT),
            lookups = snap.lookups,
            unverifiedCount = unverified,
            showIncomeCard = IncomeReminderPolicy.showCard(clock.instant(), l.summary(month).income.isPositive, reminderState.takeIf { it.month == month }),
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeUiState())

    companion object {
        const val RECENT = 5
        const val MONTHS = 6
        private const val UPCOMING = 3
        private const val UPCOMING_DAYS = 14L

        private fun runningTotal(days: List<Money>): List<Long> = days.runningFold(0L) { sum, d -> sum + d.minor }.drop(1)

        /** The next few entries due within two weeks, soonest first. */
        internal fun upcoming(rules: List<RecurringRule>, today: LocalDate, zone: ZoneId): List<Upcoming> =
            rules.mapNotNull { rule ->
                val date = RecurringSchedule.nextDue(rule, zone)?.toLocalDate() ?: return@mapNotNull null
                val amount = rule.amountFor(YearMonth.from(date)) ?: return@mapNotNull null
                Upcoming(rule, amount, date).takeIf { !date.isBefore(today) && !date.isAfter(today.plusDays(UPCOMING_DAYS)) }
            }.sortedBy { it.date }.take(UPCOMING)
    }
}
