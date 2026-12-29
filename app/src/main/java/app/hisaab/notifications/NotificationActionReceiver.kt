package app.hisaab.notifications

import app.hisaab.di.HiltBroadcastReceiver
import android.content.Context
import android.content.Intent
import app.hisaab.di.ApplicationScope
import app.hisaab.data.repository.RecurringRepository
import app.hisaab.domain.repository.TransactionRepository
import app.hisaab.schedule.IncomeReminderActions
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import java.time.YearMonth
import javax.inject.Inject

/**
 * Buttons on notifications: Confirm / Ignore on "needs confirming", Merge / Keep both on a possible duplicate,
 * "Skip this month" on a logged recurring entry, and "Remind in 3 days" on the income reminder.
 * Not exported: only our PendingIntents reach it.
 */
@AndroidEntryPoint
class NotificationActionReceiver : HiltBroadcastReceiver() {
    @Inject lateinit var transactions: TransactionRepository
    @Inject lateinit var income: IncomeReminderActions
    @Inject lateinit var recurring: RecurringRepository
    @Inject lateinit var notifier: Notifier
    @Inject lateinit var budgetAlerts: BudgetAlerts
    @Inject @ApplicationScope lateinit var scope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val work: suspend () -> Unit = when (intent.action) {
            in TRANSACTION_ACTIONS -> {
                val id = intent.getLongExtra(EXTRA_ID, 0L).takeIf { it > 0 } ?: return
                suspend {
                    when (intent.action) {
                        ACTION_CONFIRM -> transactions.confirm(id)
                        ACTION_IGNORE -> transactions.ignore(id)
                        // The kept row may still show its "Logged" notification with a Skip button: clear it too.
                        ACTION_MERGE -> recurring.mergeDuplicate(id)?.let(notifier::cancel)
                        ACTION_KEEP_BOTH -> recurring.keepBoth(id)
                        ACTION_SKIP_RECURRING -> recurring.skip(id)
                    }
                    notifier.cancel(id)
                    budgetAlerts.check()
                }
            }
            ACTION_SNOOZE_INCOME -> {
                val month = intent.getStringExtra(EXTRA_MONTH)?.let { runCatching { YearMonth.parse(it) }.getOrNull() } ?: return
                suspend { income.snooze(month) }
            }
            else -> return
        }
        launchAsync(scope) { work() }
    }

    companion object {
        const val ACTION_CONFIRM = "app.hisaab.action.CONFIRM"
        const val ACTION_IGNORE = "app.hisaab.action.IGNORE"
        const val ACTION_MERGE = "app.hisaab.action.MERGE"
        const val ACTION_KEEP_BOTH = "app.hisaab.action.KEEP_BOTH"
        const val ACTION_SKIP_RECURRING = "app.hisaab.action.SKIP_RECURRING"
        const val ACTION_SNOOZE_INCOME = "app.hisaab.action.SNOOZE_INCOME"

        /** Buttons that act on one transaction; the order sets their PendingIntent request codes. */
        val TRANSACTION_ACTIONS = listOf(ACTION_CONFIRM, ACTION_IGNORE, ACTION_MERGE, ACTION_KEEP_BOTH, ACTION_SKIP_RECURRING)
        const val EXTRA_ID = "transaction_id"
        const val EXTRA_MONTH = "month"
    }
}
