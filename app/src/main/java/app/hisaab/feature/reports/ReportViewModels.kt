package app.hisaab.feature.reports

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.hisaab.data.export.ExportFormat
import app.hisaab.data.export.ReportExporter
import app.hisaab.data.repository.ReportRepository
import app.hisaab.data.repository.StoredReport
import app.hisaab.domain.analytics.AnalyticsSource
import app.hisaab.domain.reports.ReportBuilder
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.YearMonth
import javax.inject.Inject

/** A completed month in the reports list, with its current report if one was made. */
data class ReportListItem(val month: YearMonth, val report: StoredReport?, val changes: Int)

data class ReportsUiState(val loading: Boolean = true, val items: List<ReportListItem> = emptyList(), val busyMonth: YearMonth? = null)

@HiltViewModel
class ReportsViewModel @Inject constructor(
    private val reports: ReportRepository,
    analytics: AnalyticsSource,
) : ViewModel() {
    private val busy = MutableStateFlow<YearMonth?>(null)
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    val state: StateFlow<ReportsUiState> = combine(analytics.snapshots, reports.observeCurrent(), busy) { snap, saved, b ->
        val l = snap.ledger
        val byMonth = saved.associateBy { it.month }
        // Every completed month from the first record, newest first, so older months can get a report too.
        val months = l.completedMonths.asReversed()
        ReportsUiState(
            loading = false,
            items = months.map { m ->
                val r = byMonth[m]
                ReportListItem(m, r, r?.let { ReportBuilder.changesSince(it.report, ReportBuilder.sourcesFor(l, m)) } ?: 0)
            },
            busyMonth = b,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ReportsUiState())

    fun generate(month: YearMonth) {
        if (busy.value != null) return
        busy.value = month
        viewModelScope.launch {
            runCatching { reports.generate(month) }.onFailure { _message.value = "Couldn't make the report" }
            busy.value = null
        }
    }

    fun messageShown() {
        _message.value = null
    }
}

data class ReportDetailUiState(
    val loading: Boolean = true,
    val month: YearMonth = YearMonth.of(2000, 1),
    val revisions: List<StoredReport> = emptyList(),
    /** The revision on screen; null when the month has no report yet. */
    val shown: StoredReport? = null,
    /** Transactions added, removed or changed in the month since [shown] was made (current revision only). */
    val changes: Int = 0,
    val canGenerate: Boolean = false,
    val busy: Boolean = false,
) {
    val isLatest: Boolean get() = shown != null && shown.revision == revisions.firstOrNull()?.revision
}

@HiltViewModel
class ReportDetailViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val reports: ReportRepository,
    private val exporter: ReportExporter,
    analytics: AnalyticsSource,
) : ViewModel() {
    val month: YearMonth = savedState.get<String>("month")?.let { runCatching { YearMonth.parse(it) }.getOrNull() } ?: YearMonth.now().minusMonths(1)
    private val chosenRevision = MutableStateFlow<Int?>(null)
    private val busy = MutableStateFlow(false)
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    val state: StateFlow<ReportDetailUiState> = combine(
        analytics.snapshots,
        reports.observeRevisions(month),
        chosenRevision,
        busy,
    ) { snap, revisions, chosen, b ->
        val shown = revisions.firstOrNull { it.revision == chosen } ?: revisions.firstOrNull()
        val latest = revisions.firstOrNull()
        ReportDetailUiState(
            loading = false,
            month = month,
            revisions = revisions,
            shown = shown,
            changes = latest?.let { ReportBuilder.changesSince(it.report, ReportBuilder.sourcesFor(snap.ledger, month)) } ?: 0,
            canGenerate = ReportRepository.canGenerate(snap.ledger, month),
            busy = b,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ReportDetailUiState())

    fun showRevision(revision: Int) {
        chosenRevision.value = revision
    }

    /** Makes a new revision from the current data; the old ones stay. */
    fun regenerate() {
        if (busy.value) return
        busy.value = true
        viewModelScope.launch {
            runCatching { reports.generate(month) }
                .onSuccess {
                    chosenRevision.value = null
                    _message.value = if (it.revision == 1) "Report made" else "Saved as revision ${it.revision}. Earlier revisions are kept."
                }
                .onFailure { _message.value = "Couldn't make the report" }
            busy.value = false
        }
    }

    fun export(uri: Uri, format: ExportFormat) {
        val report = state.value.shown ?: return
        viewModelScope.launch {
            runCatching { exporter.export(uri, report, format) }
                .onSuccess { _message.value = "${format.name} saved" }
                .onFailure { _message.value = "Couldn't save the ${format.name}" }
        }
    }

    fun messageShown() {
        _message.value = null
    }
}
