package app.hisaab.data.export

import android.net.Uri
import app.hisaab.data.backup.BackupFiles
import app.hisaab.data.repository.StoredReport
import app.hisaab.domain.reports.ReportCsv
import javax.inject.Inject

enum class ExportFormat(val mime: String, val extension: String) {
    PDF("application/pdf", "pdf"),
    CSV("text/csv", "csv"),
}

/** Writes a report to a file the user picked with the system file picker (no storage permission needed). */
class ReportExporter @Inject constructor(private val files: BackupFiles) {
    suspend fun export(uri: Uri, stored: StoredReport, format: ExportFormat) = files.write(uri) {
        when (format) {
            ExportFormat.PDF -> ReportPdf(stored.report, stored.revision).write(it)
            ExportFormat.CSV -> {
                it.write(BackupFiles.BOM)
                it.write(ReportCsv.write(stored.report).toByteArray(Charsets.UTF_8))
            }
        }
    }
}
