package app.hisaab.schedule

import app.hisaab.notifications.BudgetAlerts
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import app.hisaab.data.preferences.UserPreferencesRepository
import app.hisaab.data.repository.RecurringRepository
import app.hisaab.data.repository.ReminderRepository
import app.hisaab.data.repository.ReportRepository
import app.hisaab.domain.reminders.IncomeReminderPolicy
import app.hisaab.domain.reminders.ReminderSchedule
import app.hisaab.notifications.Notifier
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import java.time.Clock
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime
import javax.inject.Inject
import javax.inject.Singleton

/**
 * One inexact alarm drives the monthly work: the income reminder, the end of a snooze, the report for the month
 * that just ended and the next recurring entry. `setAndAllowWhileIdle` fires during Doze without SCHEDULE_EXACT_ALARM; a few minutes late is fine.
 * Alarms don't survive a reboot, so [SystemEventsReceiver] schedules it again.
 */
@Singleton
class MonthlyScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val prefs: UserPreferencesRepository,
    private val reminders: ReminderRepository,
    private val recurring: RecurringRepository,
    private val clock: Clock,
) {
    /** Schedules (or replaces) the next alarm and returns when it fires. */
    suspend fun schedule(zone: ZoneId = ZoneId.systemDefault()): ZonedDateTime {
        val p = prefs.general.first()
        val now = clock.instant().atZone(zone)
        val state = reminders.get(YearMonth.from(now))
        val monthly = ReminderSchedule.nextAlarm(now, p.reminderDay, p.reminderMinuteOfDay, state.snoozedUntil)
        val at = recurring.nextDue(after = now)?.takeIf { it.isBefore(monthly) } ?: monthly
        val am = context.getSystemService(AlarmManager::class.java)
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.toInstant().toEpochMilli(), alarmIntent())
        return at
    }

    private fun alarmIntent(): PendingIntent = PendingIntent.getBroadcast(
        context,
        0,
        Intent(context, AlarmReceiver::class.java).setAction(AlarmReceiver.ACTION_MONTHLY),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}

/** The monthly work itself. Every step is safe to repeat, so a late, early or extra run does no harm. */
@Singleton
class MonthlyTasks @Inject constructor(
    private val reports: ReportRepository,
    private val reminders: ReminderRepository,
    private val prefs: UserPreferencesRepository,
    private val notifier: Notifier,
    private val scheduler: MonthlyScheduler,
    private val recurring: RecurringRepository,
    private val budgetAlerts: BudgetAlerts,
    private val clock: Clock,
) {
    /**
     * Makes last month's report if it's missing, reminds about income when it's due, then schedules the next alarm.
     * [notify] is false when the app is simply opening: the report is made quietly and the home card covers income.
     */
    suspend fun run(notify: Boolean, zone: ZoneId = ZoneId.systemDefault()) {
        try {
            // Logged entries are always announced: each has a "Skip this month" button, even when the app just opened.
            notifier.recurringLogged(recurring.postDue())
            val made = reports.ensureLastMonth()
            if (made != null && notify) notifier.reportReady(made.month)
            if (notify) remindIfDue(zone)
            budgetAlerts.check()
        } finally {
            scheduler.schedule(zone)
        }
    }

    private suspend fun remindIfDue(zone: ZoneId) {
        val now = clock.instant().atZone(zone)
        val month = YearMonth.from(now)
        val p = prefs.general.first()
        val due = IncomeReminderPolicy.shouldNotify(now, reminders.hasIncome(month), reminders.get(month), p.reminderDay, p.reminderMinuteOfDay)
        if (due) {
            notifier.incomeReminder(month)
            reminders.markNotified(month)
        }
    }
}

/** Snooze and dismiss for the income reminder, shared by the home card and the notification button. */
@Singleton
class IncomeReminderActions @Inject constructor(
    private val reminders: ReminderRepository,
    private val scheduler: MonthlyScheduler,
    private val notifier: Notifier,
) {
    /** Hides the card and notification for 3 days; an alarm brings the reminder back then if income is still missing. */
    suspend fun snooze(month: YearMonth) {
        reminders.snooze(month)
        notifier.cancelIncomeReminder()
        scheduler.schedule()
    }

    /** No more reminders this month. */
    suspend fun dismiss(month: YearMonth) {
        reminders.dismiss(month)
        notifier.cancelIncomeReminder()
    }
}
