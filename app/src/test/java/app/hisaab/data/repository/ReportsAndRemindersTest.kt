package app.hisaab.data.repository

import android.app.AlarmManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.hisaab.core.model.Money
import app.hisaab.core.model.TxnStatus
import app.hisaab.core.model.TxnType
import app.hisaab.data.DbTest
import app.hisaab.data.database.DefaultSeed
import app.hisaab.data.preferences.UserPreferencesRepository
import app.hisaab.domain.analytics.AnalyticsSource
import app.hisaab.notifications.Notifier
import app.hisaab.schedule.IncomeReminderActions
import app.hisaab.schedule.MonthlyScheduler
import app.hisaab.schedule.MonthlyTasks
import app.hisaab.testing.InMemoryDataStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZonedDateTime

/** Reports, reminder state and the monthly alarm against a real in-memory database. Clock: 7 Nov 2026, 12:00 IST. */
@RunWith(AndroidJUnit4::class)
class ReportsAndRemindersTest : DbTest() {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var txns: RoomTransactionRepository
    private lateinit var prefs: UserPreferencesRepository
    private lateinit var reports: ReportRepository
    private lateinit var reminders: ReminderRepository
    private lateinit var scheduler: MonthlyScheduler
    private lateinit var tasks: MonthlyTasks
    private val oct = YearMonth.of(2026, 10)
    private val nov = YearMonth.of(2026, 11)

    @Before fun setUp() {
        txns = RoomTransactionRepository(db, clock)
        prefs = UserPreferencesRepository(InMemoryDataStore())
        val analytics = AnalyticsSource(txns, RoomCategoryRepository(db, clock), RoomAccountRepository(db, clock), app.hisaab.data.repository.RoomTxnGroupRepository(db, clock), clock)
        reports = ReportRepository(db, analytics, prefs, clock)
        reminders = ReminderRepository(db, clock)
        scheduler = MonthlyScheduler(context, prefs, reminders, RecurringRepository(db, clock), clock)
        tasks = MonthlyTasks(reports, reminders, prefs, Notifier(context, prefs), scheduler, RecurringRepository(db, clock), budgetAlerts(), clock)
    }

    private fun at(d: LocalDate) = d.atTime(12, 0).atZone(zone).toInstant()

    @Test fun `last month's report is made once, regenerating adds a revision and keeps the first`() = runBlocking {
        assertNull("no records, no report", reports.ensureLastMonth())
        val id = (txns.add(expense(amount = 3_000_00, at = at(LocalDate.of(2026, 10, 3)))) as app.hisaab.domain.repository.InsertResult.Inserted).id
        txns.add(expense(amount = 40_000_00, at = at(LocalDate.of(2026, 10, 1)), categoryId = DefaultSeed.SALARY, type = TxnType.INCOME))

        val first = reports.ensureLastMonth()
        assertNotNull(first)
        assertEquals(oct, first!!.month)
        assertEquals(1, first.revision)
        assertEquals(3_000_00, first.report.overview.netSpent)
        assertNull("already made", reports.ensureLastMonth())

        // Editing a reported transaction doesn't touch the saved report…
        txns.update(txns.get(id)!!.copy(amount = Money(3_500_00)))
        val saved = reports.current(oct)!!
        assertEquals(3_000_00, saved.report.overview.netSpent)
        // …until a new revision is made; the old one is kept.
        val second = reports.generate(oct)
        assertEquals(2, second.revision)
        assertEquals(3_500_00, second.report.overview.netSpent)
        val revisions = reports.observeRevisions(oct).first()
        assertEquals(listOf(2, 1), revisions.map { it.revision })
        assertEquals(listOf(true, false), revisions.map { it.isCurrent })
        assertEquals(3_000_00, revisions[1].report.overview.netSpent)
        assertEquals(listOf(oct), reports.observeCurrent().first().map { it.month })
    }

    @Test(expected = IllegalArgumentException::class)
    fun `the current month can't be reported`() = runBlocking<Unit> {
        txns.add(expense(at = at(LocalDate.of(2026, 11, 2))))
        reports.generate(nov)
    }

    @Test fun `reminder state, income check and snooze`() = runBlocking {
        assertFalse(reminders.hasIncome(nov))
        // Unconfirmed income doesn't count.
        txns.add(expense(amount = 1_00, categoryId = DefaultSeed.SALARY, type = TxnType.INCOME).copy(status = TxnStatus.UNVERIFIED, upiRef = "999988887777"))
        assertFalse(reminders.hasIncome(nov))
        val until = reminders.snooze(nov)
        assertEquals(now.plusSeconds(3 * 24 * 3600), until)
        reminders.markNotified(nov)
        val s = reminders.get(nov)
        assertEquals(until, s.snoozedUntil)
        assertEquals(now, s.notifiedAt)
        txns.add(expense(amount = 50_000_00, categoryId = DefaultSeed.SALARY, type = TxnType.INCOME))
        assertTrue(reminders.hasIncome(nov))
        assertTrue(reminders.observeHasIncome(nov).first())
    }

    @Test fun `alarm is set for the next reminder, a snooze end, and after the monthly tasks`() = runBlocking {
        val am = shadowOf(context.getSystemService(AlarmManager::class.java))
        prefs.setReminder(20, 8 * 60)
        val alarmAt = scheduler.schedule(zone)
        assertEquals(ZonedDateTime.of(2026, 11, 20, 8, 0, 0, 0, zone), alarmAt)
        assertEquals(alarmAt.toInstant().toEpochMilli(), am.peekNextScheduledAlarm()!!.triggerAtTime)

        // Snoozing moves the alarm to the snooze end.
        IncomeReminderActions(reminders, scheduler, Notifier(context, prefs)).snooze(nov)
        assertEquals(now.plusSeconds(3 * 24 * 3600).toEpochMilli(), am.peekNextScheduledAlarm()!!.triggerAtTime)

        // The tasks make last month's report and leave an alarm behind.
        txns.add(expense(at = at(LocalDate.of(2026, 10, 9))))
        tasks.run(notify = true, zone = zone)
        assertNotNull(reports.current(oct))
        assertNotNull(am.peekNextScheduledAlarm())
        assertEquals(Instant.ofEpochMilli(am.peekNextScheduledAlarm()!!.triggerAtTime), now.plusSeconds(3 * 24 * 3600))
    }
}
