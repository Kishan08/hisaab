package app.hisaab

import android.app.Application
import app.hisaab.data.repository.ReminderRepository
import app.hisaab.di.ApplicationScope
import app.hisaab.notifications.Notifier
import app.hisaab.receipt.ReceiptPhotos
import app.hisaab.schedule.MonthlyTasks
import dagger.Lazy
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import java.time.YearMonth
import javax.inject.Inject
import kotlin.time.Duration.Companion.hours

@HiltAndroidApp
class HisaabApp : Application() {
    @Inject lateinit var notifier: Notifier
    @Inject lateinit var receiptPhotos: ReceiptPhotos

    // Lazy: both open the database, and its key loading (and a one-time encryption of an old plain database)
    // must not run on the main thread during startup. The first get() happens on the background scope.
    @Inject lateinit var tasks: Lazy<MonthlyTasks>
    @Inject lateinit var reminders: Lazy<ReminderRepository>
    @Inject @ApplicationScope lateinit var scope: CoroutineScope

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun onCreate() {
        super.onCreate()
        notifier.createChannels()
        scope.launch { receiptPhotos.deleteLeftovers() }
        scope.launch {
            // Catch up on anything a missed alarm would have done (phone off, app force-stopped), quietly.
            runCatching { tasks.get().run(notify = false) }
        }
        scope.launch {
            // Once this month has income, a pending income reminder is out of date. The month is re-read hourly
            // so a process that lives past month-end watches the new month.
            flow { while (true) { emit(YearMonth.now()); delay(1.hours) } }
                .distinctUntilChanged()
                .flatMapLatest { reminders.get().observeHasIncome(it) }
                .filter { it }
                .collect { notifier.cancelIncomeReminder() }
        }
    }
}
