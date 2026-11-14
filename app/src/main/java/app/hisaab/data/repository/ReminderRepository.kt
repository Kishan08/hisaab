package app.hisaab.data.repository

import androidx.room.withTransaction
import app.hisaab.data.database.HisaabDatabase
import app.hisaab.data.database.entity.ReminderStateEntity
import app.hisaab.domain.reminders.ReminderSchedule
import app.hisaab.domain.reminders.ReminderState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.time.Clock
import java.time.Instant
import java.time.YearMonth
import javax.inject.Inject
import javax.inject.Singleton

/** Per-month income reminder state (dismissed, snoozed, notified) and whether the month has income yet. */
@Singleton
class ReminderRepository @Inject constructor(private val db: HisaabDatabase, private val clock: Clock) {
    private val dao = db.reminderDao()
    private val transactions = db.transactionDao()

    fun observe(month: YearMonth): Flow<ReminderState> = dao.observe(month.toString()).map { it.toState(month) }

    suspend fun get(month: YearMonth): ReminderState = dao.get(month.toString()).toState(month)

    fun observeHasIncome(month: YearMonth): Flow<Boolean> = transactions.observeHasIncome(month.toString())

    suspend fun hasIncome(month: YearMonth): Boolean = transactions.hasIncome(month.toString())

    /** Hides the card and holds the notification for [ReminderSchedule.SNOOZE]. Returns when it ends. */
    suspend fun snooze(month: YearMonth): Instant {
        val until = clock.instant().plus(ReminderSchedule.SNOOZE)
        update(month) { it.copy(snoozedUntil = until) }
        return until
    }

    /** No more reminders for [month]. Next month starts fresh. */
    suspend fun dismiss(month: YearMonth) = update(month) { it.copy(dismissedAt = clock.instant()) }

    suspend fun markNotified(month: YearMonth) = update(month) { it.copy(notifiedAt = clock.instant()) }

    /** Read, change and write in one transaction, so a snooze racing a "notified" mark can't undo it. */
    private suspend fun update(month: YearMonth, change: (ReminderState) -> ReminderState) = db.withTransaction {
        val s = change(get(month))
        dao.upsert(ReminderStateEntity(month.toString(), s.dismissedAt?.toEpochMilli(), s.snoozedUntil?.toEpochMilli(), s.notifiedAt?.toEpochMilli()))
    }

    private fun ReminderStateEntity?.toState(month: YearMonth) = ReminderState(
        month = month,
        dismissedAt = this?.dismissedAt?.let(Instant::ofEpochMilli),
        snoozedUntil = this?.snoozedUntil?.let(Instant::ofEpochMilli),
        notifiedAt = this?.notifiedAt?.let(Instant::ofEpochMilli),
    )
}
