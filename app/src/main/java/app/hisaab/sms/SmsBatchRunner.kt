package app.hisaab.sms

import app.hisaab.notifications.BudgetAlerts
import android.content.Context
import android.net.Uri
import app.hisaab.core.model.TxnStatus
import app.hisaab.data.preferences.UserPreferencesRepository
import app.hisaab.di.ApplicationScope
import app.hisaab.notifications.Notifier
import app.hisaab.parser.SmsMessage
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.Duration
import java.time.ZonedDateTime
import javax.inject.Inject
import javax.inject.Singleton

data class BatchSummary(
    val checked: Int = 0,
    val saved: Int = 0,
    val unconfirmed: Int = 0,
    val alreadyRecorded: Int = 0,
    /** FILL_TEXT only: messages whose text was added. */
    val textAdded: Int = 0,
)

enum class BatchKind { INBOX, XML, CSV, FILL_TEXT }

/** How far back "Scan older messages" reads. Phones often keep years of SMS; "everything" reads all of them. */
enum class ScanRange(val label: String, val months: Long?) {
    MONTHS_6("Last 6 months", 6),
    YEAR_1("Last 12 months", 12),
    YEARS_2("Last 2 years", 24),
    ALL("Everything on this phone", null),
}

sealed interface BatchState {
    data object Idle : BatchState
    data class Running(val kind: BatchKind, val done: Int, val total: Int?) : BatchState
    data class Done(val kind: BatchKind, val summary: BatchSummary) : BatchState
    data class Failed(val kind: BatchKind, val message: String) : BatchState
}

/** Inbox scans and file imports. Runs in the application scope so leaving the screen doesn't stop it. */
@Singleton
class SmsBatchRunner @Inject constructor(
    @ApplicationContext private val context: Context,
    private val processor: SmsProcessor,
    private val prefs: UserPreferencesRepository,
    private val notifier: Notifier,
    private val budgetAlerts: BudgetAlerts,
    private val clock: Clock,
    @ApplicationScope private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow<BatchState>(BatchState.Idle)
    val state: StateFlow<BatchState> = _state.asStateFlow()

    val isRunning get() = _state.value is BatchState.Running

    fun reset() {
        if (!isRunning) _state.value = BatchState.Idle
    }

    /** First scan looks back [FIRST_SCAN]; later scans start a day before the previous one (fingerprints skip repeats). */
    fun scanInbox(notifyWhenDone: Boolean = false) = launch(BatchKind.INBOX) { tally ->
        requireSmsAccess("scan")
        val startedAt = clock.millis()
        val last = prefs.general.first().lastInboxScanMillis ?: 0L
        val since = if (last > 0) last - Duration.ofDays(1).toMillis() else startedAt - FIRST_SCAN.toMillis()
        readInbox(since, startedAt, tally)
        if (notifyWhenDone) notifier.scanFinished(tally.summary.saved, tally.summary.unconfirmed)
    }

    /**
     * Reads messages older than the regular scans reach (the first scan only looks back [FIRST_SCAN]).
     * Messages already seen are skipped by fingerprint, so overlapping ranges are safe. Each transaction is
     * dated from the message (or its received time), so it lands in the month it happened.
     */
    fun scanOlder(range: ScanRange) = launch(BatchKind.INBOX) { tally ->
        requireSmsAccess("scan")
        val startedAt = clock.millis()
        val since = range.months?.let { ZonedDateTime.now(clock).minusMonths(it).toInstant().toEpochMilli() } ?: 0L
        readInbox(since, startedAt, tally)
    }

    /**
     * Adds text to messages recorded before Hisaab kept SMS text, by matching inbox messages on fingerprint.
     * Nothing is re-processed: transactions don't change and no notifications are shown.
     */
    fun fillTextFromInbox() = launch(BatchKind.FILL_TEXT) { tally ->
        requireSmsAccess("read")
        InboxReader.read(context, 0L, onTotal = { tally.total = it }) { sms -> tally.fill(sms) }
    }

    private fun requireSmsAccess(verb: String) {
        if (!SmsPermissions.canRead(context)) error("Allow SMS access to $verb your messages")
    }

    private suspend fun readInbox(sinceMillis: Long, startedAt: Long, tally: Tally) {
        InboxReader.read(context, sinceMillis, onTotal = { tally.total = it }) { tally.add(it, SmsOrigin.INBOX) }
        // Never move the regular scan's starting point backwards.
        val last = prefs.general.first().lastInboxScanMillis ?: 0L
        if (startedAt > last) prefs.setLastInboxScan(startedAt)
    }

    fun importXml(uri: Uri) = launch(BatchKind.XML) { tally ->
        val input = context.contentResolver.openInputStream(uri) ?: error("Couldn't open the file")
        input.use { SmsBackupXml.read(it) { sms -> tally.add(sms, SmsOrigin.IMPORT) } }
    }

    fun importCsv(uri: Uri) = launch(BatchKind.CSV) { tally ->
        val input = context.contentResolver.openInputStream(uri) ?: error("Couldn't open the file")
        input.bufferedReader().use { SmsCsv.read(it, clock.zone, clock.millis()) { sms -> tally.add(sms, SmsOrigin.IMPORT) } }
    }

    private inner class Tally(val kind: BatchKind) {
        var total: Int? = null
        var summary = BatchSummary()
        suspend fun add(sms: SmsMessage, origin: SmsOrigin) {
            val r = processor.process(sms, origin)
            summary = summary.copy(
                checked = summary.checked + 1,
                saved = summary.saved + if (r is ProcessResult.Saved || r is ProcessResult.Linked) 1 else 0,
                unconfirmed = summary.unconfirmed + if ((r is ProcessResult.Saved && r.status == TxnStatus.UNVERIFIED) || r is ProcessResult.Linked) 1 else 0,
                alreadyRecorded = summary.alreadyRecorded + if (r is ProcessResult.Duplicate) 1 else 0,
            )
            progress()
        }

        suspend fun fill(sms: SmsMessage) {
            val added = processor.fillMissingText(sms)
            summary = summary.copy(checked = summary.checked + 1, textAdded = summary.textAdded + if (added) 1 else 0)
            progress()
        }

        private fun progress() {
            if (summary.checked % 10 == 0 || summary.checked == total) _state.value = BatchState.Running(kind, summary.checked, total)
        }
    }

    private fun launch(kind: BatchKind, block: suspend (Tally) -> Unit): Boolean {
        if (isRunning) return false
        _state.value = BatchState.Running(kind, 0, null)
        scope.launch {
            val tally = Tally(kind)
            _state.value = try {
                block(tally)
                if (tally.summary.saved > 0) budgetAlerts.check(notify = false)
                BatchState.Done(kind, tally.summary)
            } catch (e: SmsCsv.FormatException) {
                BatchState.Failed(kind, e.message ?: "Unreadable file")
            } catch (e: org.xmlpull.v1.XmlPullParserException) {
                BatchState.Failed(kind, "This isn't an SMS backup XML file")
            } catch (e: IllegalStateException) {
                BatchState.Failed(kind, e.message ?: "Something went wrong")
            } catch (e: java.io.IOException) {
                BatchState.Failed(kind, "Couldn't read the file")
            } catch (e: SecurityException) {
                BatchState.Failed(kind, "Permission to read messages was removed")
            }
        }
        return true
    }

    companion object {
        val FIRST_SCAN: Duration = Duration.ofDays(90)
    }
}
