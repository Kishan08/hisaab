package app.hisaab.domain.reminders

import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime

/** What the user did with this month's income reminder. */
data class ReminderState(
    val month: YearMonth,
    val dismissedAt: Instant? = null,
    val snoozedUntil: Instant? = null,
    val notifiedAt: Instant? = null,
)

/**
 * When the income reminder and the monthly report check happen. Times are local wall-clock times in the user's
 * current time zone, so moving to another zone keeps "9:00 on the 1st".
 */
object ReminderSchedule {
    val SNOOZE: Duration = Duration.ofDays(3)

    /** The reminder moment for [month]: day [day] (1–28, so it exists in every month) at [minuteOfDay]. */
    fun reminderAt(month: YearMonth, day: Int, minuteOfDay: Int, zone: ZoneId): ZonedDateTime {
        require(day in 1..28) { "day must be 1–28" }
        require(minuteOfDay in 0 until 24 * 60) { "minute of day out of range" }
        // atZone moves a time inside a DST gap forward, so the reminder still happens that day.
        return month.atDay(day).atTime(LocalTime.of(minuteOfDay / 60, minuteOfDay % 60)).atZone(zone)
    }

    /** The first reminder moment strictly after [now]. */
    fun nextReminder(now: ZonedDateTime, day: Int, minuteOfDay: Int): ZonedDateTime {
        val thisMonth = reminderAt(YearMonth.from(now), day, minuteOfDay, now.zone)
        return if (thisMonth.isAfter(now)) thisMonth else reminderAt(YearMonth.from(now).plusMonths(1), day, minuteOfDay, now.zone)
    }

    /**
     * When the next alarm should fire: the next income reminder, the next report check (the 1st, at the reminder
     * time) or the end of a snooze, whichever is soonest.
     */
    fun nextAlarm(now: ZonedDateTime, day: Int, minuteOfDay: Int, snoozedUntil: Instant?): ZonedDateTime {
        val candidates = listOfNotNull(
            nextReminder(now, day, minuteOfDay),
            nextReminder(now, 1, minuteOfDay),
            snoozedUntil?.takeIf { it.isAfter(now.toInstant()) }?.atZone(now.zone),
        )
        return candidates.minBy { it.toInstant() }
    }
}

object IncomeReminderPolicy {
    /**
     * Notify once the reminder time has passed, only if there's no income for the month and the user hasn't
     * dismissed it. A snooze delays it; when the snooze ends it notifies once more.
     */
    fun shouldNotify(now: ZonedDateTime, hasIncome: Boolean, state: ReminderState, day: Int, minuteOfDay: Int): Boolean {
        if (hasIncome || state.dismissedAt != null) return false
        if (YearMonth.from(now) != state.month) return false
        val due = ReminderSchedule.reminderAt(state.month, day, minuteOfDay, now.zone)
        if (now.isBefore(due)) return false
        val nowI = now.toInstant()
        val snooze = state.snoozedUntil
        if (snooze != null && nowI.isBefore(snooze)) return false
        val notified = state.notifiedAt ?: return true
        // Already notified: only again when a snooze ended after that notification.
        return snooze != null && notified.isBefore(snooze)
    }

    /** The home card shows all month until income is added, unless dismissed or snoozed. */
    fun showCard(now: Instant, hasIncome: Boolean, state: ReminderState?): Boolean {
        if (hasIncome) return false
        if (state == null) return true
        if (state.dismissedAt != null) return false
        return state.snoozedUntil?.let { !now.isBefore(it) } ?: true
    }
}
