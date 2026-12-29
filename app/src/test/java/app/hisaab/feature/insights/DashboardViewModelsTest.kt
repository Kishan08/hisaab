package app.hisaab.feature.insights

import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.hisaab.core.model.Money
import app.hisaab.core.model.TxnStatus
import app.hisaab.core.model.TxnType
import app.hisaab.data.DbTest
import app.hisaab.data.database.DefaultSeed
import app.hisaab.data.repository.RoomAccountRepository
import app.hisaab.data.repository.RoomCategoryRepository
import app.hisaab.data.repository.RoomTransactionRepository
import app.hisaab.domain.analytics.AnalyticsSource
import app.hisaab.feature.home.HomeViewModel
import app.hisaab.feature.home.TrendMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.YearMonth

/** Dashboard view models against a real in-memory database (clock fixed at 7 Nov 2026). */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class DashboardViewModelsTest : DbTest() {
    private val main = UnconfinedTestDispatcher()
    private val collectors = CoroutineScope(Job() + Dispatchers.Default)
    private lateinit var txns: RoomTransactionRepository
    private lateinit var analytics: AnalyticsSource

    @Before fun setUp() {
        Dispatchers.setMain(main)
        txns = RoomTransactionRepository(db, clock)
        analytics = AnalyticsSource(txns, RoomCategoryRepository(db, clock), RoomAccountRepository(db, clock), app.hisaab.data.repository.RoomTxnGroupRepository(db, clock), clock)
    }

    @After fun tearDown() {
        collectors.cancel()
        Dispatchers.resetMain()
    }

    private fun at(date: LocalDate) = date.atTime(12, 0).atZone(zone).toInstant()

    private fun seed() = runBlocking {
        txns.add(expense(amount = 3_000_00, at = at(LocalDate.of(2026, 10, 3))))
        txns.add(expense(amount = 1_000_00, at = at(LocalDate.of(2026, 11, 2))))
        txns.add(expense(amount = 500_00, at = at(LocalDate.of(2026, 11, 3)), categoryId = DefaultSeed.TRANSPORT))
        txns.add(expense(amount = 40_000_00, at = at(LocalDate.of(2026, 11, 1)), categoryId = DefaultSeed.SALARY, type = TxnType.INCOME))
        // Unconfirmed: shown as a count, never in totals.
        txns.add(expense(amount = 9_999_00, at = at(LocalDate.of(2026, 11, 4))).copy(status = TxnStatus.UNVERIFIED, upiRef = "111122223333"))
    }

    private fun waitFor(condition: () -> Boolean) = runBlocking {
        withTimeout(5_000) {
            while (!condition()) {
                main.scheduler.advanceUntilIdle()
                delay(10)
            }
        }
    }

    @Test fun `home shows confirmed totals, breakdown, trend and comparison`() {
        seed()
        val prefs = app.hisaab.data.preferences.UserPreferencesRepository(app.hisaab.testing.InMemoryDataStore())
        val reminders = app.hisaab.data.repository.ReminderRepository(db, clock)
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val actions = app.hisaab.schedule.IncomeReminderActions(
            reminders,
            app.hisaab.schedule.MonthlyScheduler(ctx, prefs, reminders, app.hisaab.data.repository.RecurringRepository(db, clock), clock),
            app.hisaab.notifications.Notifier(ctx, prefs),
        )
        val vm = HomeViewModel(analytics, txns, reminders, app.hisaab.data.repository.RecurringRepository(db, clock), app.hisaab.data.repository.BudgetRepository(db), actions, clock)
        collectors.launch { vm.state.collect {} }
        waitFor { !vm.state.value.loading && vm.state.value.recent.size == 5 }
        val ui = vm.state.value
        assertEquals(Money(1_500_00), ui.summary!!.netSpent)
        assertEquals(Money(40_000_00), ui.summary!!.income)
        assertEquals(1, ui.unverifiedCount)
        // November has income, so no "add your income" card.
        assertEquals(false, ui.showIncomeCard)
        assertEquals(listOf(DefaultSeed.FOOD, DefaultSeed.TRANSPORT), ui.breakdown.map { it.categoryId })
        // Records start in October, so the trend shows October and November only.
        assertEquals(listOf("Oct", "Nov"), ui.trend.map { it.label })
        assertEquals(Money(3_000_00), ui.trend[0].amount)
        assertTrue(ui.trend.last().partial)
        // October up to the 7th: ₹3,000 spent on the 3rd.
        assertEquals(Money(3_000_00), ui.lastMonthSoFar)
        // Running totals: up to today for this month, every day for last month.
        assertEquals(listOf(0L, 1_000_00L, 1_500_00L, 1_500_00L, 1_500_00L, 1_500_00L, 1_500_00L), ui.pace)
        assertEquals(31, ui.lastPace.size)
        assertEquals(listOf(0L, 0L, 3_000_00L), ui.lastPace.take(3))

        vm.setTrendMode(TrendMode.YEARLY)
        waitFor { vm.state.value.trendMode == TrendMode.YEARLY }
        assertEquals(listOf("2026"), vm.state.value.trend.map { it.label })
    }

    @Test fun `insights tab follows the chosen period`() {
        seed()
        val vm = InsightsViewModel(analytics)
        collectors.launch { vm.state.collect {} }
        waitFor { !vm.state.value.loading && vm.state.value.hasData }
        assertEquals(Money(1_500_00), vm.state.value.summary!!.netSpent)
        assertEquals(30, vm.state.value.daily.size)

        vm.setPeriod(InsightsPeriod.LAST_3)
        waitFor { vm.state.value.controls.period == InsightsPeriod.LAST_3 }
        val ui = vm.state.value
        assertEquals(Money(4_500_00), ui.summary!!.netSpent)
        assertEquals(Money(4_000_00), ui.categories.first().amount)
        // The charts start at the first record, and the average uses full months only: October alone.
        assertEquals(2, ui.history.size)
        assertEquals(Money(3_000_00), ui.historyAverage)

        vm.setDailyMonth(YearMonth.of(2026, 10))
        waitFor { vm.state.value.dailyMonth == YearMonth.of(2026, 10) }
        assertEquals(Money(3_000_00), vm.state.value.daily[2])
    }

    @Test fun `category and month detail read their route arguments`() {
        seed()
        val cat = CategoryDetailViewModel(SavedStateHandle(mapOf("id" to DefaultSeed.FOOD, "month" to "2026-11")), analytics, app.hisaab.data.repository.BudgetRepository(db))
        collectors.launch { cat.state.collect {} }
        waitFor { !cat.state.value.loading }
        val st = cat.state.value.stats!!
        assertEquals(Money(1_000_00), st.amount)
        assertEquals(Money(3_000_00), st.average)
        // Both confirmed and unconfirmed food transactions are listed; only the confirmed one counts.
        assertEquals(2, cat.state.value.transactions.size)

        val month = MonthDetailViewModel(SavedStateHandle(mapOf("month" to "2026-10")), analytics)
        collectors.launch { month.state.collect {} }
        waitFor { !month.state.value.loading }
        assertEquals(YearMonth.of(2026, 10), month.state.value.month)
        assertEquals(Money(3_000_00), month.state.value.summary!!.netSpent)
        assertEquals(1, month.state.value.transactions.size)
    }
}
