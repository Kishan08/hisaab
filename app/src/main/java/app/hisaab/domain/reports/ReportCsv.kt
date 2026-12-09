package app.hisaab.domain.reports

import java.math.BigDecimal
import java.time.YearMonth
import java.util.Currency

/**
 * A report as one CSV table (RFC 4180). Every row has the same columns, so it opens cleanly in a spreadsheet:
 * section, item, amount, share %, transactions, previous month, change vs previous %, average, change vs average %.
 * Amounts are plain decimals in the report currency (e.g. 1234.50), built from minor units without floating point.
 */
object ReportCsv {
    val HEADER = listOf(
        "section", "item", "amount", "share_pct", "transactions",
        "previous_month", "change_vs_previous_pct", "historical_average", "change_vs_average_pct",
    )

    fun write(r: MonthlyReport): String {
        val digits = runCatching { Currency.getInstance(r.currency).defaultFractionDigits }.getOrDefault(2).coerceAtLeast(0)
        fun amt(minor: Long?) = minor?.let { BigDecimal.valueOf(it, digits).toPlainString() }.orEmpty()
        fun pct(p: Int?) = p?.toString().orEmpty()
        val rows = mutableListOf<List<String>>()
        fun row(section: String, item: String, amount: Long? = null, share: Int? = null, count: Int? = null,
                previous: Long? = null, vsPrev: Int? = null, average: Long? = null, vsAvg: Int? = null) {
            rows += listOf(section, item, amt(amount), pct(share), count?.toString().orEmpty(), amt(previous), pct(vsPrev), amt(average), pct(vsAvg))
        }

        val o = r.overview
        val h = r.history
        rows += listOf("report", "Month", r.month) + List(HEADER.size - 3) { "" }
        rows += listOf("report", "Currency", r.currency) + List(HEADER.size - 3) { "" }
        row("overview", "Total income", o.income, count = o.incomeCount)
        row("overview", "Total spending (after refunds)", o.netSpent, count = o.expenseCount, average = h.averageMonthly, vsAvg = h.changeVsAveragePct)
        row("overview", "Refunds", o.refunded, count = o.refundCount)
        row("overview", "Net savings", o.saved, share = o.savingsRatePct)
        row("overview", "Invested (part of savings)", o.invested)
        row("overview", "Transactions", count = o.transactionCount)
        row("overview", "Average daily spending", o.averageDaily)
        r.categories.forEach { c ->
            row("category", c.name, c.amount, c.pct, c.count, c.previous, c.changeVsPreviousPct, c.average, c.changeVsAveragePct)
        }
        r.increases.forEach { row("increase", it.name, it.current, previous = it.previous, vsPrev = it.pct) }
        r.decreases.forEach { row("decrease", it.name, it.current, previous = it.previous, vsPrev = it.pct) }
        r.methods.forEach { row("payment_method", methodLabel(it.method), it.amount, it.pct, it.count) }
        h.highest?.let { row("history", "Highest month ${it.month}", it.amount) }
        h.lowest?.let { row("history", "Lowest month ${it.month}", it.amount) }
        h.trend.forEach { row("trend", it.month, it.spent) }
        r.insights.forEach { row("insight", it.text) }

        return buildString {
            append(HEADER.joinToString(",")).append("\r\n")
            rows.forEach { cells -> append(cells.joinToString(",") { cell(it) }).append("\r\n") }
        }
    }

    /** Quotes when needed and stops spreadsheet formula injection in text (numbers are never prefixed). */
    fun cell(value: String): String {
        val safe = if (value.isNotEmpty() && value[0] in "=+-@\t\r" && !isNumber(value)) "'$value" else value
        return if (safe.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + safe.replace("\"", "\"\"") + "\"" else safe
    }

    private fun isNumber(s: String) = s.matches(Regex("-?\\d+(\\.\\d+)?"))

    fun fileName(month: YearMonth, ext: String) = "hisaab-report-$month.$ext"

    fun methodLabel(method: String): String = when (method) {
        "UPI" -> "UPI"
        "DEBIT_CARD" -> "Debit card"
        "CREDIT_CARD" -> "Credit card"
        "CASH" -> "Cash"
        "BANK_TRANSFER" -> "Bank transfer"
        else -> "Other"
    }
}
