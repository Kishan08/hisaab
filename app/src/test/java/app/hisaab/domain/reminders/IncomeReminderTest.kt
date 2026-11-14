package app.hisaab.domain.reminders

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime

class IncomeReminderTest {
    private val ist = ZoneId.of("Asia/Kolkata")
    private val nov = YearMonth.of(2026, 11)
    private fun at(s: String, zone: ZoneId = ist): ZonedDateTime = LocalDateTime.parse(s).atZone(zone)
    private val nine = 9 * 60

    @Test fun `next reminder is this month's if still ahead, otherwise next month's`() {
        assertEquals(at("2026-11-01T09:00"), ReminderSchedule.nextReminder(at("2026-11-01T08:59"), 1, nine))
        assertEquals(at("2026-12-01T09:00"), ReminderSchedule.nextReminder(at("2026-11-01T09:00"), 1, nine))
        assertEquals(at("2027-01-28T21:30"), ReminderSchedule.nextReminder(at("2026-12-28T22:00"), 28, 21 * 60 + 30))
        // February: day 28 always exists.
        assertEquals(at("2027-02-28T09:00"), ReminderSchedule.nextReminder(at("2027-02-10T00:00"), 28, nine))
    }

    @Test fun `local wall-clock time, including a DST gap`() {
        val ny = ZoneId.of("America/New_York")
        // 8 Mar 2026 02:30 doesn't exist in New York; it moves forward to 03:30 the same day.
        val r = ReminderSchedule.reminderAt(YearMonth.of(2026, 3), 8, 2 * 60 + 30, ny)
        assertEquals(LocalDateTime.parse("2026-03-08T03:30"), r.toLocalDateTime())
    }

    @Test fun `next alarm is the soonest of reminder, report check and snooze end`() {
        val now = at("2026-11-02T10:00")
        // Reminder on the 5th comes before the report check on 1 Dec.
        assertEquals(at("2026-11-05T09:00"), ReminderSchedule.nextAlarm(now, 5, nine, null))
        // Reminder on the 1st already passed: next is 1 Dec, unless a snooze ends sooner.
        assertEquals(at("2026-12-01T09:00"), ReminderSchedule.nextAlarm(now, 1, nine, null))
        val snooze = now.plusDays(3).toInstant()
        assertEquals(snooze, ReminderSchedule.nextAlarm(now, 1, nine, snooze).toInstant())
        // A snooze that already ended is ignored.
        assertEquals(at("2026-12-01T09:00"), ReminderSchedule.nextAlarm(now, 1, nine, now.minusHours(1).toInstant()))
    }

    @Test fun `notify only when due, without income, not dismissed, not snoozed, once`() {
        val s = ReminderState(nov)
        val due = at("2026-11-01T09:05")
        assertTrue(IncomeReminderPolicy.shouldNotify(due, hasIncome = false, s, 1, nine))
        assertFalse("before the time", IncomeReminderPolicy.shouldNotify(at("2026-11-01T08:00"), false, s, 1, nine))
        assertFalse("income exists", IncomeReminderPolicy.shouldNotify(due, true, s, 1, nine))
        assertFalse("dismissed", IncomeReminderPolicy.shouldNotify(due, false, s.copy(dismissedAt = due.toInstant()), 1, nine))
        val notified = s.copy(notifiedAt = due.toInstant())
        assertFalse("already notified", IncomeReminderPolicy.shouldNotify(due.plusHours(5), false, notified, 1, nine))
        // Snoozed after the notification: quiet until it ends, then once more.
        val snoozed = notified.copy(snoozedUntil = due.plusDays(3).toInstant())
        assertFalse(IncomeReminderPolicy.shouldNotify(due.plusDays(2), false, snoozed, 1, nine))
        assertTrue(IncomeReminderPolicy.shouldNotify(due.plusDays(3), false, snoozed, 1, nine))
        val again = snoozed.copy(notifiedAt = due.plusDays(3).toInstant())
        assertFalse(IncomeReminderPolicy.shouldNotify(due.plusDays(4), false, again, 1, nine))
        // State from another month never triggers.
        assertFalse(IncomeReminderPolicy.shouldNotify(due.plusMonths(1), false, s, 1, nine))
    }

    @Test fun `home card follows income, dismiss and snooze`() {
        val now = at("2026-11-03T10:00").toInstant()
        assertTrue(IncomeReminderPolicy.showCard(now, false, null))
        assertFalse(IncomeReminderPolicy.showCard(now, true, null))
        assertFalse(IncomeReminderPolicy.showCard(now, false, ReminderState(nov, dismissedAt = now)))
        val snoozed = ReminderState(nov, snoozedUntil = now.plus(Duration.ofDays(3)))
        assertFalse(IncomeReminderPolicy.showCard(now, false, snoozed))
        assertTrue(IncomeReminderPolicy.showCard(now.plus(Duration.ofDays(3)), false, snoozed))
    }
}
