package app.hisaab.notifications

import app.hisaab.domain.budgets.BudgetStatus
import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import app.hisaab.MainActivity
import app.hisaab.R
import app.hisaab.core.model.MoneyFormat
import app.hisaab.core.model.Transaction
import app.hisaab.core.model.TxnDetail
import app.hisaab.core.model.TxnStatus
import app.hisaab.core.model.TxnType
import app.hisaab.data.preferences.UserPreferencesRepository
import app.hisaab.data.repository.LoggedEntry
import app.hisaab.navigation.DeepLinks
import app.hisaab.sms.DetectionNotifier
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/** Builds Hisaab's notifications. They show only parsed fields (amount, merchant, category), never the SMS text. */
@Singleton
class Notifier @Inject constructor(
    @ApplicationContext private val context: Context,
    private val prefs: UserPreferencesRepository,
) : DetectionNotifier, BudgetNotifier {

    fun createChannels() {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannels(
            listOf(
                NotificationChannel(CHANNEL_DETECTED, "Detected transactions", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "A payment or deposit was found in a bank SMS"
                },
                NotificationChannel(CHANNEL_REVIEW, "Needs confirming", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Transactions that are not counted until you confirm them"
                },
                NotificationChannel(CHANNEL_INCOME, "Income reminder", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "A monthly reminder to add your income, only when it's missing"
                },
                NotificationChannel(CHANNEL_REPORT, "Monthly reports", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Your report for the month that just ended is ready"
                },
                NotificationChannel(CHANNEL_RECURRING, "Recurring entries", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "An EMI, SIP, salary or other recurring entry was logged for you"
                },
                NotificationChannel(CHANNEL_BUDGET, "Budgets", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "A budget is almost used, or its limit is reached"
                },
            ),
        )
    }

    fun hasPermission(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun canNotify(): Boolean {
        // Called from background work only; reading one preference is quick.
        val enabled = runBlocking { prefs.general.first().notificationsEnabled }
        return hasPermission() && enabled && NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    override fun transactionDetected(transaction: Transaction, categoryName: String?, accountName: String?) {
        if (!canNotify()) return
        val t = transaction
        if (t.isPendingDuplicate) return possibleDuplicate(t.id, MoneyFormat.format(t.amount, t.currency), t.merchant)
        val amount = MoneyFormat.format(t.amount, t.currency)
        val at = t.merchant?.let { " at $it" }.orEmpty()
        val from = t.merchant?.let { " from $it" }.orEmpty()
        val unconfirmed = t.status == TxnStatus.UNVERIFIED
        val title = when (t.type) {
            TxnType.EXPENSE -> if (unconfirmed) "Confirm $amount spent$at" else "$amount spent$at"
            TxnType.INCOME -> if (unconfirmed) "Confirm $amount received$from" else "$amount received$from"
            TxnType.REFUND -> "$amount refund$from"
            TxnType.TRANSFER -> "$amount moved between your accounts?"
            TxnType.EXCLUDED -> if (t.detail == TxnDetail.FAILED) "$amount payment failed" else "$amount returned to you"
        }
        val text = when {
            t.type == TxnType.EXCLUDED -> "Not counted in your totals"
            t.type == TxnType.TRANSFER -> "Looks like a transfer. Confirm to record it."
            unconfirmed -> listOfNotNull(categoryName, "not counted until you confirm").joinToString(" · ")
            else -> listOfNotNull(categoryName, accountName).joinToString(" · ")
        }
        val id = notificationId(t.id)
        val builder = NotificationCompat.Builder(context, if (unconfirmed) CHANNEL_REVIEW else CHANNEL_DETECTED)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(openUri("hisaab://transaction/${t.id}", id))
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            // On a locked screen show only that something happened, not amounts or merchants.
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(
                NotificationCompat.Builder(context, CHANNEL_DETECTED)
                    .setSmallIcon(R.drawable.ic_launcher_foreground)
                    .setContentTitle(if (unconfirmed) "A transaction needs confirming" else "Transaction recorded")
                    .build(),
            )
        if (unconfirmed) {
            builder.addAction(0, "Confirm", action(NotificationActionReceiver.ACTION_CONFIRM, t.id))
            builder.addAction(0, "Ignore", action(NotificationActionReceiver.ACTION_IGNORE, t.id))
        } else if (t.type != TxnType.EXCLUDED && t.type != TxnType.TRANSFER) {
            builder.addAction(0, "Change category", openUri("hisaab://edit?id=${t.id}", id + 1))
        }
        post(id, builder)
    }

    /**
     * Entries a recurring rule just logged: "Skip this month" on each, or one summary after a long catch-up. A
     * possible duplicate of a bank SMS gets Merge / Keep both instead.
     */
    fun recurringLogged(entries: List<LoggedEntry>) {
        if (!canNotify() || entries.isEmpty()) return
        val (duplicates, logged) = entries.partition { it.isPossibleDuplicate }
        duplicates.forEach { possibleDuplicate(it.transactionId, MoneyFormat.format(it.amount), it.ruleName) }
        if (logged.size > MAX_SEPARATE_LOGGED) {
            val builder = NotificationCompat.Builder(context, CHANNEL_RECURRING)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle("Logged ${logged.size} recurring entries")
                .setContentText("Months that came due while the app wasn't running")
                .setContentIntent(openUri(DeepLinks.RECURRING, RECURRING_ID))
                .setAutoCancel(true)
            return post(RECURRING_ID, builder)
        }
        logged.forEach { e ->
            val id = notificationId(e.transactionId)
            val builder = NotificationCompat.Builder(context, CHANNEL_RECURRING)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle("Logged: ${e.ruleName} ${MoneyFormat.format(e.amount)}")
                .setContentText("Recurring entry, counted in your totals")
                .setContentIntent(openUri("hisaab://transaction/${e.transactionId}", id))
                .setAutoCancel(true)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(publicVersion(CHANNEL_RECURRING, "Recurring entry logged"))
                .addAction(0, "Skip this month", action(NotificationActionReceiver.ACTION_SKIP_RECURRING, e.transactionId))
            post(id, builder)
        }
    }

    /** [transactionId] is held unconfirmed because it looks like the same payment as another row. */
    private fun possibleDuplicate(transactionId: Long, amount: String, name: String?) {
        val id = notificationId(transactionId)
        val builder = NotificationCompat.Builder(context, CHANNEL_REVIEW)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("$amount${name?.let { " ($it)" }.orEmpty()} already logged?")
            .setContentText("A bank SMS and an entry you already have look like one payment. Not counted until you choose.")
            .setContentIntent(openUri("hisaab://transaction/$transactionId", id))
            .setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion(CHANNEL_REVIEW, "A transaction needs confirming"))
            .addAction(0, "Merge", action(NotificationActionReceiver.ACTION_MERGE, transactionId))
            .addAction(0, "Keep both", action(NotificationActionReceiver.ACTION_KEEP_BOTH, transactionId))
        post(id, builder)
    }

    private fun publicVersion(channel: String, title: String) = NotificationCompat.Builder(context, channel)
        .setSmallIcon(R.drawable.ic_launcher_foreground)
        .setContentTitle(title)
        .build()

    fun scanFinished(found: Int, unconfirmed: Int) {
        if (!canNotify() || found == 0) return
        val builder = NotificationCompat.Builder(context, if (unconfirmed > 0) CHANNEL_REVIEW else CHANNEL_DETECTED)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("Found $found ${if (found == 1) "transaction" else "transactions"} in your messages")
            .setContentText(if (unconfirmed > 0) "$unconfirmed need confirming" else "All recorded")
            .setContentIntent(openUri(if (unconfirmed > 0) "hisaab://review" else "hisaab://transactions", SCAN_ID))
            .setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
        post(SCAN_ID, builder)
    }

    /** Reminder to add this month's income. Shown only when the month has no income (checked by the caller). */
    fun incomeReminder(month: YearMonth) {
        if (!canNotify()) return
        val name = month.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH)
        val add = openUri(DeepLinks.ADD_INCOME, INCOME_ID)
        val snooze = PendingIntent.getBroadcast(
            context,
            INCOME_ID,
            Intent(context, NotificationActionReceiver::class.java)
                .setAction(NotificationActionReceiver.ACTION_SNOOZE_INCOME)
                .putExtra(NotificationActionReceiver.EXTRA_MONTH, month.toString()),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val builder = NotificationCompat.Builder(context, CHANNEL_INCOME)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("Add your $name income")
            .setContentText("So your savings for $name are accurate.")
            .setContentIntent(add)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .addAction(0, "Add income", add)
            .addAction(0, "Remind in 3 days", snooze)
        post(INCOME_ID, builder)
    }

    fun cancelIncomeReminder() = NotificationManagerCompat.from(context).cancel(INCOME_ID)

    /** The report for a month that just ended was made. */
    fun reportReady(month: YearMonth) {
        if (!canNotify()) return
        val name = month.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH)
        val builder = NotificationCompat.Builder(context, CHANNEL_REPORT)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("Your $name report is ready")
            .setContentText("Spending, savings and how $name compared with other months.")
            .setContentIntent(openUri("${DeepLinks.REPORT}/$month", REPORT_ID))
            .setAutoCancel(true)
            // The text has no amounts, but keep the lock screen to a plain line like the other notifications.
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(
                NotificationCompat.Builder(context, CHANNEL_REPORT)
                    .setSmallIcon(R.drawable.ic_launcher_foreground)
                    .setContentTitle("Monthly report ready")
                    .build(),
            )
        post(REPORT_ID, builder)
    }

    /** A budget passed 80% or 100%. The later one replaces the earlier. */
    override fun budgetReached(status: BudgetStatus, categoryName: String?) {
        if (!canNotify()) return
        val name = categoryName?.let { "$it budget" } ?: "Monthly budget"
        val limit = MoneyFormat.format(status.budget.limit)
        val title = when {
            status.left.isNegative -> "$name over by ${MoneyFormat.format(-status.left)}"
            status.left.isZero -> "$name used up"
            else -> "$name ${status.pct}% used"
        }
        val spent = "${MoneyFormat.format(status.spent)} spent of $limit"
        val builder = NotificationCompat.Builder(context, CHANNEL_BUDGET)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(if (status.left.isPositive) "$spent · ${MoneyFormat.format(status.left)} left this month" else "$spent this month")
            .setContentIntent(openUri(DeepLinks.BUDGETS, BUDGET_ID))
            .setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion(CHANNEL_BUDGET, "Budget update"))
        // Tagged, so a budget's id can't clash with a transaction's.
        post(status.budget.id.toInt(), builder, tag = BUDGET_TAG)
    }

    override fun cancelBudget(budgetId: Long) = NotificationManagerCompat.from(context).cancel(BUDGET_TAG, budgetId.toInt())

    fun cancel(transactionId: Long) = NotificationManagerCompat.from(context).cancel(notificationId(transactionId))

    @SuppressLint("MissingPermission") // checked in canNotify()
    private fun post(id: Int, builder: NotificationCompat.Builder, tag: String? = null) {
        NotificationManagerCompat.from(context).notify(tag, id, builder.build())
    }

    /** Explicit intent to our own activity; there is no exported deep-link filter, so other apps can't open these. */
    private fun openUri(uri: String, requestCode: Int): PendingIntent {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uri), context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(context, requestCode, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun action(action: String, transactionId: Long): PendingIntent {
        val intent = Intent(context, NotificationActionReceiver::class.java)
            .setAction(action)
            .putExtra(NotificationActionReceiver.EXTRA_ID, transactionId)
        // A distinct request code per transaction and button, so one PendingIntent doesn't replace another.
        val code = (transactionId * ACTION_SLOTS + NotificationActionReceiver.TRANSACTION_ACTIONS.indexOf(action) + 1).toInt()
        return PendingIntent.getBroadcast(context, code, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    companion object {
        const val CHANNEL_DETECTED = "transactions_detected"
        const val CHANNEL_REVIEW = "review_needed"
        const val CHANNEL_INCOME = "income_reminder"
        const val CHANNEL_REPORT = "monthly_report"
        const val CHANNEL_RECURRING = "recurring_logged"
        const val CHANNEL_BUDGET = "budgets"
        private const val SCAN_ID = 1
        const val INCOME_ID = 2
        const val REPORT_ID = 3
        private const val RECURRING_ID = 4
        private const val BUDGET_ID = 5
        private const val BUDGET_TAG = "budget"
        private const val MAX_SEPARATE_LOGGED = 3
        private const val ACTION_SLOTS = 8
        fun notificationId(transactionId: Long) = (1_000 + transactionId * 2).toInt()
    }
}
