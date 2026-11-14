package app.hisaab.data.repository

import androidx.room.withTransaction
import app.hisaab.data.database.HisaabDatabase
import app.hisaab.data.database.entity.MonthlyReportEntity
import app.hisaab.data.preferences.UserPreferencesRepository
import app.hisaab.domain.analytics.AnalyticsSource
import app.hisaab.domain.analytics.Ledger
import app.hisaab.domain.reports.MonthlyReport
import app.hisaab.domain.reports.ReportBuilder
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Clock
import java.time.Instant
import java.time.YearMonth
import javax.inject.Inject
import javax.inject.Singleton

/** One saved revision of a month's report. */
data class StoredReport(
    val id: Long,
    val month: YearMonth,
    val revision: Int,
    val generatedAt: Instant,
    val isCurrent: Boolean,
    val report: MonthlyReport,
)

/**
 * Saved monthly reports. A report is a frozen snapshot: it's never updated in place. Regenerating adds a new
 * revision and keeps the old ones, so history never changes silently.
 */
@Singleton
class ReportRepository @Inject constructor(
    private val db: HisaabDatabase,
    private val analytics: AnalyticsSource,
    private val prefs: UserPreferencesRepository,
    private val clock: Clock,
) {
    private val dao = db.reportDao()

    // The alarm, app start and the Regenerate button can race; one report at a time.
    private val mutex = Mutex()

    fun observeCurrent(): Flow<List<StoredReport>> = dao.observeCurrent().map { it.mapNotNull(::toStored) }

    fun observeRevisions(month: YearMonth): Flow<List<StoredReport>> =
        dao.observeRevisions(month.toString()).map { it.mapNotNull(::toStored) }

    suspend fun current(month: YearMonth): StoredReport? = dao.current(month.toString())?.let(::toStored)

    /** Saves a new revision of [month]'s report from the data as it is now. */
    suspend fun generate(month: YearMonth): StoredReport = mutex.withLock {
        val snap = analytics.snapshots.first()
        require(canGenerate(snap.ledger, month)) { "No report can be made for $month" }
        save(month, snap.ledger, snap.lookups.categories, snap.lookups.groups)
    }

    /**
     * Makes the first report for the last completed month when there are records and no report yet.
     * Returns the new report, or null when nothing was made. Safe to call any number of times.
     */
    suspend fun ensureLastMonth(): StoredReport? = mutex.withLock {
        val snap = analytics.snapshots.first()
        val month = snap.ledger.lastCompletedMonth
        if (!canGenerate(snap.ledger, month) || dao.latestRevision(month.toString()) > 0) return null
        save(month, snap.ledger, snap.lookups.categories, snap.lookups.groups)
    }

    private suspend fun save(
        month: YearMonth,
        ledger: Ledger,
        categories: Map<Long, app.hisaab.core.model.Category>,
        groups: Map<Long, app.hisaab.core.model.TxnGroup>,
    ): StoredReport {
        val now = clock.instant()
        val currency = prefs.general.first().currency
        val report = ReportBuilder.build(ledger, month, categories, currency, now, groups)
        val key = month.toString()
        val entity = db.withTransaction {
            val revision = dao.latestRevision(key) + 1
            dao.clearCurrent(key)
            val e = MonthlyReportEntity(
                yearMonth = key,
                revision = revision,
                generatedAt = now.toEpochMilli(),
                isCurrent = true,
                // Staleness is worked out by comparing the report's sources with the data, not stored.
                isStale = false,
                schemaVersion = MonthlyReport.SCHEMA_VERSION,
                payloadJson = report.encode(),
            )
            e.copy(id = dao.insert(e))
        }
        return StoredReport(entity.id, month, entity.revision, now, true, report)
    }

    private fun toStored(e: MonthlyReportEntity): StoredReport? {
        // A report saved by a newer app version can't be read safely; leave it out rather than misread it.
        if (e.schemaVersion > MonthlyReport.SCHEMA_VERSION) return null
        val report = runCatching { MonthlyReport.decode(e.payloadJson) }.getOrNull() ?: return null
        return StoredReport(e.id, YearMonth.parse(e.yearMonth), e.revision, Instant.ofEpochMilli(e.generatedAt), e.isCurrent, report)
    }

    companion object {
        /** Completed months from the first record onwards. */
        fun canGenerate(ledger: Ledger, month: YearMonth): Boolean =
            month.isBefore(ledger.currentMonth) && ledger.firstMonth?.let { !month.isBefore(it) } == true
    }
}
