package app.hisaab.sms

import app.hisaab.notifications.BudgetAlerts
import app.hisaab.di.HiltBroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import app.hisaab.data.preferences.UserPreferencesRepository
import app.hisaab.di.ApplicationScope
import app.hisaab.di.logFailure
import app.hisaab.parser.SmsMessage
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import javax.inject.Inject

/**
 * Receives each incoming SMS (a protected broadcast only the system can send). Processing happens here in goAsync
 * rather than in WorkManager, because WorkManager would write the message text into its own database.
 * Hisaab only reads: it isn't the default SMS app and can't delete or change messages.
 */
@AndroidEntryPoint
class SmsReceiver : HiltBroadcastReceiver() {
    @Inject lateinit var processor: SmsProcessor
    @Inject lateinit var prefs: UserPreferencesRepository
    @Inject lateinit var budgetAlerts: BudgetAlerts
    @Inject @ApplicationScope lateinit var scope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        val now = System.currentTimeMillis()
        // Long messages arrive in parts; join them per sender.
        val messages = parts.filterNotNull().groupBy { it.originatingAddress.orEmpty() }.map { (sender, list) ->
            val ts = list.first().timestampMillis
            SmsMessage(sender, list.joinToString("") { it.messageBody.orEmpty() }, if (ts in 1..now) ts else now)
        }
        launchAsync(scope) {
            if (!prefs.general.first().smsMonitoring) return@launchAsync
            // One message failing must not drop the others in the same broadcast.
            val results = messages.map { m -> runCatching { processor.process(m, SmsOrigin.LIVE) }.onFailure { logFailure("SMS", it) }.getOrNull() }
            // Most SMS aren't payments, and a check reads every transaction.
            if (results.any { it is ProcessResult.Saved }) budgetAlerts.check()
        }
    }
}
