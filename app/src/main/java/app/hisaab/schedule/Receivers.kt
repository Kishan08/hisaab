package app.hisaab.schedule

import android.content.Context
import android.content.Intent
import app.hisaab.di.ApplicationScope
import app.hisaab.di.HiltBroadcastReceiver
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import javax.inject.Inject

/** The monthly alarm. Not exported: only our own PendingIntent reaches it. */
@AndroidEntryPoint
class AlarmReceiver : HiltBroadcastReceiver() {
    @Inject lateinit var tasks: MonthlyTasks
    @Inject @ApplicationScope lateinit var scope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action != ACTION_MONTHLY) return
        launchAsync(scope) {
            tasks.run(notify = true)
        }
    }

    companion object {
        const val ACTION_MONTHLY = "app.hisaab.action.MONTHLY"
    }
}

/**
 * Reboot, clock and time zone changes, and app updates: alarms are lost or now point at the wrong moment.
 * Exported only because the system sends these; all of them are protected broadcasts and anything else is ignored.
 */
@AndroidEntryPoint
class SystemEventsReceiver : HiltBroadcastReceiver() {
    @Inject lateinit var tasks: MonthlyTasks
    @Inject @ApplicationScope lateinit var scope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val action = intent.action ?: return
        if (action !in HANDLED) return
        launchAsync(scope) {
            // After a reboot, a reminder that fell while the phone was off is still shown.
            tasks.run(notify = action == Intent.ACTION_BOOT_COMPLETED)
        }
    }

    companion object {
        val HANDLED = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
        )
    }
}
