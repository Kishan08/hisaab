package app.hisaab.notifications

import app.hisaab.di.HiltBroadcastReceiver
import android.content.Context
import android.content.Intent
import app.hisaab.di.ApplicationScope
import app.hisaab.domain.repository.TransactionRepository
import app.hisaab.schedule.IncomeReminderActions
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import java.time.YearMonth
import javax.inject.Inject

/**
 * Buttons on notifications: Confirm / Ignore on "needs confirming", and "Remind in 3 days" on the income reminder.
 * Not exported: only our PendingIntents reach it.
 */
@AndroidEntryPoint
class NotificationActionReceiver : HiltBroadcastReceiver() {
    @Inject lateinit var transactions: TransactionRepository
    @Inject lateinit var income: IncomeReminderActions
    @Inject lateinit var notifier: Notifier
    @Inject @ApplicationScope lateinit var scope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val work: suspend () -> Unit = when (intent.action) {
            ACTION_CONFIRM, ACTION_IGNORE -> {
                val id = intent.getLongExtra(EXTRA_ID, 0L).takeIf { it > 0 } ?: return
                suspend {
                    if (intent.action == ACTION_CONFIRM) transactions.confirm(id) else transactions.ignore(id)
                    notifier.cancel(id)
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
        const val ACTION_SNOOZE_INCOME = "app.hisaab.action.SNOOZE_INCOME"
        const val EXTRA_ID = "transaction_id"
        const val EXTRA_MONTH = "month"
    }
}
