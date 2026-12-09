package app.hisaab.data.export

import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import app.hisaab.core.model.Money
import app.hisaab.core.model.MoneyFormat
import app.hisaab.domain.reports.MonthlyReport
import app.hisaab.domain.reports.ReportChange
import app.hisaab.domain.reports.ReportCsv
import java.io.OutputStream
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/**
 * Draws a report as an A4 PDF with the framework PdfDocument (no library). Text is real text, so it can be
 * searched and copied. Content flows onto new pages as needed; every page has a footer.
 */
class ReportPdf(private val report: MonthlyReport, private val revision: Int, private val zone: ZoneId = ZoneId.systemDefault()) {
    private val month = YearMonth.parse(report.month)
    private val monthTitle = "${month.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH)} ${month.year}"

    private val doc = PdfDocument()
    private var page: PdfDocument.Page? = null
    private var pageNo = 0
    private var y = 0f
    private val canvas: Canvas get() = page!!.canvas

    private fun paint(size: Float, color: Int = INK, bold: Boolean = false, align: Paint.Align = Paint.Align.LEFT) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = size
        this.color = color
        typeface = Typeface.create(Typeface.SANS_SERIF, if (bold) Typeface.BOLD else Typeface.NORMAL)
        textAlign = align
    }

    private val body = paint(10f)
    private val bodyMuted = paint(9f, MUTED)
    private val bold = paint(10f, bold = true)
    private val h2 = paint(13f, bold = true)

    private fun money(minor: Long) = MoneyFormat.format(Money(minor), report.currency)

    fun write(out: OutputStream) {
        try {
            newPage()
            header()
            overview()
            trend()
            categories()
            changes()
            history()
            insights()
            methods()
            finishPage()
            doc.writeTo(out)
        } finally {
            doc.close()
        }
    }

    // --- pages ---

    private fun newPage() {
        finishPage()
        pageNo++
        page = doc.startPage(PdfDocument.PageInfo.Builder(W, H, pageNo).create())
        y = if (pageNo == 1) 0f else M
    }

    private fun finishPage() {
        val p = page ?: return
        val c = p.canvas
        c.drawLine(M, H - 34f, W - M, H - 34f, Paint().apply { color = RULE; strokeWidth = 0.6f })
        c.drawText("Hisaab · Report for $monthTitle · Revision $revision", M, H - 20f, bodyMuted)
        c.drawText("Page $pageNo", W - M, H - 20f, paint(9f, MUTED, align = Paint.Align.RIGHT))
        doc.finishPage(p)
        page = null
    }

    /** Starts a new page when [height] doesn't fit above the footer. */
    private fun ensure(height: Float) {
        if (y + height > H - 48f) newPage()
    }

    private fun section(title: String, minBody: Float = 60f) {
        ensure(28f + minBody)
        y += 20f
        canvas.drawText(title, M, y, h2)
        y += 12f
    }

    // --- sections ---

    private fun header() {
        canvas.drawRect(0f, 0f, W.toFloat(), 96f, Paint().apply { color = PRIMARY })
        canvas.drawText("HISAAB · MONTHLY REPORT", M, 34f, paint(9f, 0xCCFFFFFF.toInt(), bold = true))
        canvas.drawText(monthTitle, M, 64f, paint(24f, WHITE, bold = true))
        val generated = DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a", Locale.ENGLISH)
            .format(Instant.ofEpochMilli(report.generatedAtMillis).atZone(zone))
        canvas.drawText("Revision $revision · made $generated", M, 82f, paint(9f, 0xDDFFFFFF.toInt()))
        y = 96f
    }

    private fun overview() {
        section("Overview", 110f)
        val o = report.overview
        val invested = o.invested.takeIf { it > 0 }?.let { "${money(it)} invested" }
        fun note(vararg parts: String?) = parts.filterNotNull().joinToString(" · ").ifEmpty { null }
        val saved = when {
            o.income == 0L -> Triple("Saved", "–", note("No income recorded", invested))
            o.saved < 0 -> Triple("Spent beyond income", money(-o.saved), invested)
            else -> Triple("Saved", money(o.saved), note(o.savingsRatePct?.let { "$it% of income" }, invested))
        }
        val cells = listOf(
            Triple("Income", money(o.income), countText(o.incomeCount)),
            Triple("Spent", money(o.netSpent), if (o.refunded > 0) "after ${money(o.refunded)} refunds" else countText(o.expenseCount)),
            saved,
            Triple("Transactions", o.transactionCount.toString(), null),
            Triple("Average per day", money(o.averageDaily), "over ${o.days} days"),
            Triple(
                "Usual month",
                report.history.averageMonthly?.let(::money) ?: "–",
                report.history.changeVsAveragePct?.let { "This month ${signedPct(it)}" } ?: "Not enough history yet",
            ),
        )
        val colW = (W - 2 * M - 2 * GAP) / 3
        val boxH = 50f
        cells.chunked(3).forEach { row ->
            row.forEachIndexed { i, (label, value, note) ->
                val x = M + i * (colW + GAP)
                canvas.drawRoundRect(RectF(x, y, x + colW, y + boxH), 8f, 8f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = TILE })
                canvas.drawText(label, x + 10f, y + 15f, bodyMuted)
                canvas.drawText(value, x + 10f, y + 31f, paint(13f, bold = true))
                if (note != null) canvas.drawText(fit(note, bodyMuted, colW - 20f), x + 10f, y + 43f, bodyMuted)
            }
            y += boxH + GAP
        }
    }

    private fun trend() {
        val points = report.history.trend
        if (points.size < 2) return
        section("Spending over time", 150f)
        val top = y + 8f
        val chartH = 110f
        val left = M + 46f
        val right = W - M
        val max = maxOf(points.maxOf { it.spent }, report.history.averageMonthly ?: 0L, 1L)
        val axis = paint(8f, MUTED, align = Paint.Align.RIGHT)
        val grid = Paint().apply { color = RULE; strokeWidth = 0.5f }
        for (i in 0..2) {
            val v = max * i / 2
            val gy = top + chartH - chartH * i / 2
            canvas.drawLine(left, gy, right, gy, grid)
            canvas.drawText(MoneyFormat.compact(Money(v), report.currency), left - 4f, gy + 3f, axis)
        }
        val slot = (right - left) / points.size
        val barW = minOf(slot * 0.6f, 28f)
        val label = paint(8f, MUTED, align = Paint.Align.CENTER)
        points.forEachIndexed { i, p ->
            val h = chartH * p.spent / max
            val cx = left + slot * i + slot / 2
            val isThis = p.month == report.month
            canvas.drawRoundRect(
                RectF(cx - barW / 2, top + chartH - h, cx + barW / 2, top + chartH),
                3f, 3f,
                Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (isThis) PRIMARY else PRIMARY_LIGHT },
            )
            val m = YearMonth.parse(p.month)
            canvas.drawText(m.month.getDisplayName(TextStyle.SHORT, Locale.ENGLISH), cx, top + chartH + 12f, label)
        }
        report.history.averageMonthly?.let { avg ->
            val ay = top + chartH - chartH * avg / max
            canvas.drawLine(left, ay, right, ay, Paint().apply {
                color = TEAL; strokeWidth = 1f; style = Paint.Style.STROKE; pathEffect = DashPathEffect(floatArrayOf(4f, 3f), 0f)
            })
            canvas.drawText("Average ${money(avg)}", right, ay - 4f, paint(8f, TEAL, align = Paint.Align.RIGHT))
        }
        y = top + chartH + 20f
    }

    private fun categories() {
        if (report.categories.isEmpty()) return
        section("Categories", 60f)
        val cols = floatArrayOf(M, M + 190f, M + 260f, M + 300f, M + 340f, M + 430f)
        val headers = listOf("Category", "Amount", "Share", "Txns", "vs last month", "vs average")
        fun rowText(cells: List<String>, p: Paint, pRight: Paint) {
            cells.forEachIndexed { i, t ->
                if (i == 0) canvas.drawText(fit(t, p, cols[1] - cols[0] - 50f), cols[0], y, p)
                else canvas.drawText(t, colRight(cols, i), y, pRight)
            }
        }
        y += 4f
        rowText(headers, paint(8.5f, MUTED, bold = true), paint(8.5f, MUTED, bold = true, align = Paint.Align.RIGHT))
        y += 6f
        canvas.drawLine(M, y, W - M, y, Paint().apply { color = RULE; strokeWidth = 0.6f })
        val right = paint(10f, align = Paint.Align.RIGHT)
        report.categories.forEach { c ->
            ensure(18f)
            y += 15f
            rowText(
                listOf(
                    c.name,
                    money(c.amount),
                    "${c.pct}%",
                    c.count.toString(),
                    c.previous?.let { p -> c.changeVsPreviousPct?.let(::signedPct) ?: if (p == 0L) "new" else "–" } ?: "–",
                    if (c.baselineMonths == 0) "–" else c.changeVsAveragePct?.let(::signedPct) ?: "–",
                ),
                body,
                right,
            )
        }
        y += 6f
        ensure(14f)
        y += 8f
        canvas.drawText("Averages use the completed months before ${month.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH)}, from each category's first use.", M, y, bodyMuted)
    }

    private fun colRight(cols: FloatArray, i: Int): Float = when (i) {
        1 -> cols[2] - 6f
        2 -> cols[3] - 6f
        3 -> cols[4] - 6f
        4 -> cols[5] - 6f
        else -> W - M
    }

    private fun changes() {
        if (!report.hasPreviousMonth) return
        if (report.increases.isEmpty() && report.decreases.isEmpty()) return
        section("Changes from last month", 40f)
        fun list(title: String, items: List<ReportChange>) {
            if (items.isEmpty()) return
            ensure(30f)
            y += 14f
            canvas.drawText(title, M, y, bold)
            items.forEach { c ->
                val change = when {
                    c.previous == 0L -> "new this month"
                    c.current == 0L -> "none this month"
                    else -> "${if (c.delta > 0) "+" else "−"}${money(kotlin.math.abs(c.delta))} (${signedPct(c.pct ?: 0)})"
                }
                wrapped("${c.name}: ${money(c.previous)} → ${money(c.current)}, $change", body, indent = 10f)
            }
        }
        list("Went up", report.increases)
        list("Went down", report.decreases)
    }

    private fun history() {
        val h = report.history
        section("Compared with your history", 40f)
        if (!h.enoughHistory) {
            wrapped(
                "Not enough history yet: ${h.baselineMonths} completed ${if (h.baselineMonths == 1) "month" else "months"} before this one. " +
                    "Comparisons with your usual spending need at least 3.",
                body,
            )
        }
        val lines = buildList {
            h.averageMonthly?.let { add("Average monthly spending: ${money(it)} (based on ${h.baselineMonths} ${if (h.baselineMonths == 1) "month" else "months"})") }
            listOf(3 to h.rolling3, 6 to h.rolling6, 12 to h.rolling12).forEach { (n, v) -> v?.let { add("$n-month average: ${money(it)}") } }
            h.highest?.let { add("Highest month: ${monthName(it.month)}, ${money(it.amount)}${if (it.month == report.month) " (this month)" else ""}") }
            h.lowest?.let { add("Lowest month: ${monthName(it.month)}, ${money(it.amount)}${if (it.month == report.month) " (this month)" else ""}") }
            h.longTermChangePct?.let { add("Last 3 months against the 3 before: ${signedPct(it)}") }
            if (h.consistentIncreases.isNotEmpty()) add("Up three months running: ${h.consistentIncreases.joinToString()}")
            if (h.consistentDecreases.isNotEmpty()) add("Down three months running: ${h.consistentDecreases.joinToString()}")
        }
        lines.forEach { wrapped("•  $it", body) }
    }

    private fun insights() {
        if (report.insights.isEmpty()) return
        section("Observations", 30f)
        report.insights.forEach { wrapped("•  ${it.text}", body) }
    }

    private fun methods() {
        if (report.methods.isEmpty()) return
        section("Payment methods", 30f)
        report.methods.forEach { m ->
            ensure(16f)
            y += 14f
            canvas.drawText(ReportCsv.methodLabel(m.method), M, y, body)
            canvas.drawText("${money(m.amount)} · ${m.pct}% · ${countText(m.count)}", W - M, y, paint(10f, align = Paint.Align.RIGHT))
        }
        ensure(30f)
        y += 24f
        wrapped("Made on this device by Hisaab. Only confirmed transactions are included; transfers between your own accounts, failed and reversed payments are not counted.", bodyMuted)
    }

    // --- text helpers ---

    /** Draws [text] wrapped to the page width, moving down line by line. */
    private fun wrapped(text: String, p: Paint, indent: Float = 0f) {
        val width = W - 2 * M - indent
        val words = text.split(' ')
        var line = StringBuilder()
        val lines = mutableListOf<String>()
        words.forEach { w ->
            val next = if (line.isEmpty()) w else "$line $w"
            if (p.measureText(next) > width && line.isNotEmpty()) {
                lines += line.toString()
                line = StringBuilder(w)
            } else {
                line = StringBuilder(next)
            }
        }
        if (line.isNotEmpty()) lines += line.toString()
        lines.forEach {
            ensure(15f)
            y += 14f
            canvas.drawText(it, M + indent, y, p)
        }
    }

    private fun fit(text: String, p: Paint, width: Float): String {
        if (p.measureText(text) <= width) return text
        var t = text
        while (t.isNotEmpty() && p.measureText("$t…") > width) t = t.dropLast(1)
        return "$t…"
    }

    private fun monthName(ym: String) = YearMonth.parse(ym).let { "${it.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH)} ${it.year}" }

    private fun countText(n: Int) = if (n == 1) "1 transaction" else "$n transactions"

    private fun signedPct(p: Int) = when {
        p > 0 -> "+$p%"
        p < 0 -> "−${-p}%"
        else -> "same"
    }

    companion object {
        /** A4 in PostScript points. */
        const val W = 595
        const val H = 842
        private const val M = 40f
        private const val GAP = 8f
        private const val INK = 0xFF1B1830.toInt()
        private const val MUTED = 0xFF5E5A75.toInt()
        private const val RULE = 0xFFD9D4F2.toInt()
        private const val TILE = 0xFFF4F2FB.toInt()
        private const val PRIMARY = 0xFF5B4BDB.toInt()
        private const val PRIMARY_LIGHT = 0xFFC6BFFF.toInt()
        private const val TEAL = 0xFF0F7B6C.toInt()
        private const val WHITE = 0xFFFFFFFF.toInt()
    }
}
