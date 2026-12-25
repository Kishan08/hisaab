package app.hisaab.domain.reports

import app.hisaab.core.model.Category
import app.hisaab.core.model.Transaction
import app.hisaab.core.model.TxnGroup
import app.hisaab.core.model.parts
import app.hisaab.domain.analytics.IntMath
import app.hisaab.domain.analytics.InsightGenerator
import app.hisaab.domain.analytics.Ledger
import app.hisaab.domain.analytics.MonthRange
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.YearMonth

/**
 * A frozen monthly report. Saved as JSON and never changed afterwards: regenerating creates a new revision.
 * All amounts are minor units (paise) as Long; percentages are whole numbers. Category names, icons and colours
 * are copied in, so renaming a category later doesn't rewrite history.
 */
@Serializable
data class MonthlyReport(
    val schemaVersion: Int = SCHEMA_VERSION,
    /** "yyyy-MM". */
    val month: String,
    val generatedAtMillis: Long,
    val currency: String,
    val overview: ReportOverview,
    val categories: List<ReportCategory>,
    val increases: List<ReportChange>,
    val decreases: List<ReportChange>,
    /** False when the previous month is before the first record, so there is nothing to compare with. */
    val hasPreviousMonth: Boolean,
    val history: ReportHistory,
    val insights: List<ReportInsight>,
    val methods: List<ReportMethod>,
    /** Top groups by spending (ungrouped spending left out). Missing in reports made before groups existed. */
    val groups: List<ReportGroup> = emptyList(),
    /** Spending per day, index 0 is the 1st. */
    val daily: List<Long>,
    /** What the report was built from, to tell later whether transactions in the month changed. */
    val sources: List<ReportSource>,
) {
    val yearMonth: YearMonth get() = YearMonth.parse(month)

    companion object {
        const val SCHEMA_VERSION = 1
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        fun decode(text: String): MonthlyReport = json.decodeFromString(serializer(), text)
    }

    fun encode(): String = json.encodeToString(serializer(), this)
}

@Serializable
data class ReportOverview(
    val income: Long,
    val spent: Long,
    val refunded: Long,
    /** Spending after refunds. */
    val netSpent: Long,
    val saved: Long,
    val savingsRatePct: Int?,
    val transactionCount: Int,
    val expenseCount: Int,
    val incomeCount: Int,
    val refundCount: Int,
    val averageDaily: Long,
    val days: Int,
    /** Put into investment categories; part of [saved], not of spending. Missing (0) in reports made before 0.2.0. */
    val invested: Long = 0,
)

@Serializable
data class ReportCategory(
    val categoryId: Long?,
    val name: String,
    val icon: String?,
    val color: String?,
    val amount: Long,
    val pct: Int,
    val count: Int,
    /** Null when the previous month is before the category was first used. */
    val previous: Long?,
    val changeVsPreviousPct: Int?,
    /** Average of the completed months before this one, from the category's first use. */
    val average: Long?,
    val baselineMonths: Int,
    val changeVsAveragePct: Int?,
)

/** A category that went up or down against the previous month. [pct] is null when there was nothing before. */
@Serializable
data class ReportChange(val categoryId: Long?, val name: String, val previous: Long, val current: Long, val pct: Int?) {
    val delta: Long get() = current - previous
}

@Serializable
data class ReportMonthValue(val month: String, val amount: Long)

@Serializable
data class ReportTrendPoint(val month: String, val spent: Long, val income: Long)

@Serializable
data class ReportHistory(
    /** Completed months before this one that the average uses. */
    val baselineMonths: Int,
    val averageMonthly: Long?,
    val changeVsAveragePct: Int?,
    val rolling3: Long?,
    val rolling6: Long?,
    val rolling12: Long?,
    /** Highest and lowest spending months from the first record up to and including this month. */
    val highest: ReportMonthValue?,
    val lowest: ReportMonthValue?,
    /** Up to 12 months ending with this one, from the first record. */
    val trend: List<ReportTrendPoint>,
    /** Last 3 months against the 3 before them; null with fewer than 6 months of records. */
    val longTermChangePct: Int?,
    /** Categories that went up (or down) three months running, ending with this month. */
    val consistentIncreases: List<String>,
    val consistentDecreases: List<String>,
) {
    /** Fewer than 3 completed months before this one is too little to call anything "usual". */
    val enoughHistory: Boolean get() = baselineMonths >= MIN_HISTORY

    companion object {
        const val MIN_HISTORY = 3
    }
}

@Serializable
data class ReportInsight(val text: String, val tone: String)

/** A group's spending in the month. Name, icon and colour are copied in, like categories. */
@Serializable
data class ReportGroup(
    val groupId: Long,
    val name: String,
    val icon: String,
    val color: String,
    val amount: Long,
    /** Share of the month's total spending. */
    val pct: Int,
    val count: Int,
)

@Serializable
data class ReportMethod(val method: String, val amount: Long, val pct: Int, val count: Int)

/** A counted transaction and a hash of the fields that affect the report (amount, type, category, method, day). */
@Serializable
data class ReportSource(val id: Long, val hash: Int)

object ReportBuilder {

    /** Builds the report for a completed [month]. Uses only data up to [month] for comparisons. */
    const val TOP_GROUPS = 5

    fun build(
        ledger: Ledger,
        month: YearMonth,
        categories: Map<Long, Category>,
        currency: String,
        generatedAt: Instant,
        groups: Map<Long, TxnGroup> = emptyMap(),
    ): MonthlyReport {
        require(month.isBefore(ledger.currentMonth)) { "Reports are made only for completed months" }
        val first = ledger.firstMonth
        require(first != null && !month.isBefore(first)) { "No records on or before $month" }
        fun name(id: Long?) = id?.let(categories::get)?.name ?: "Uncategorised"

        val s = ledger.summary(month)
        val single = MonthRange.single(month)
        val overview = ReportOverview(
            income = s.income.minor,
            spent = s.spent.minor,
            refunded = s.refunded.minor,
            netSpent = s.netSpent.minor,
            saved = s.saved.minor,
            savingsRatePct = s.savingsRatePct,
            transactionCount = s.transactionCount,
            expenseCount = s.expenseCount,
            incomeCount = s.incomeCount,
            refundCount = s.refundCount,
            averageDaily = ledger.averageDaily(month)?.minor ?: 0,
            days = month.lengthOfMonth(),
            invested = s.invested.minor,
        )

        val lines = ledger.categorySpend(single).map { c ->
            val st = ledger.categoryStats(c.categoryId, month)
            val cat = c.categoryId?.let(categories::get)
            ReportCategory(
                categoryId = c.categoryId,
                name = name(c.categoryId),
                icon = cat?.icon,
                color = cat?.color,
                amount = c.amount.minor,
                pct = c.pct,
                count = c.count,
                previous = st.previousMonth?.minor,
                changeVsPreviousPct = st.changeVsPreviousPct,
                average = st.average?.minor,
                baselineMonths = st.baselineMonths,
                changeVsAveragePct = st.changeVsAveragePct,
            )
        }

        // Changes against the previous month, including categories that stopped (current 0) or started (previous 0).
        val prevMonth = month.minusMonths(1)
        val hasPrevious = !prevMonth.isBefore(first)
        val changes = if (!hasPrevious) emptyList() else {
            val pair = MonthRange(prevMonth, month)
            val ids = ledger.categorySpend(pair).map { it.categoryId }
            val byMonth = ledger.categoryByMonth(pair, ids)
            ids.mapNotNull { id ->
                val (p, c) = byMonth.getValue(id).let { it[0].minor.coerceAtLeast(0) to it[1].minor.coerceAtLeast(0) }
                if (p == c) null else ReportChange(id, name(id), p, c, IntMath.change(c, p))
            }
        }

        val total = ledger.totalStats(month)
        val months = MonthRange(first, month).months
        val spentBy = months.associateWith { ledger.summary(it).netSpent.minor }
        val history = ReportHistory(
            baselineMonths = total.baselineMonths,
            averageMonthly = total.average?.minor,
            changeVsAveragePct = total.changeVsAveragePct,
            rolling3 = total.rolling3?.minor,
            rolling6 = total.rolling6?.minor,
            rolling12 = total.rolling12?.minor,
            highest = months.takeIf { it.size >= 2 }?.asReversed()?.maxByOrNull { spentBy.getValue(it) }
                ?.let { ReportMonthValue(it.toString(), spentBy.getValue(it)) },
            lowest = months.takeIf { it.size >= 2 }?.asReversed()?.minByOrNull { spentBy.getValue(it) }
                ?.let { ReportMonthValue(it.toString(), spentBy.getValue(it)) },
            trend = months.takeLast(12).map { m -> ledger.summary(m).let { ReportTrendPoint(m.toString(), it.netSpent.minor, it.income.minor) } },
            longTermChangePct = months.takeIf { it.size >= 6 }?.let { ms ->
                val recent = ms.takeLast(3).sumOf(spentBy::getValue)
                val before = ms.dropLast(3).takeLast(3).sumOf(spentBy::getValue)
                IntMath.change(recent, before)
            },
            consistentIncreases = runs(ledger, months, ::name, increasing = true),
            consistentDecreases = runs(ledger, months, ::name, increasing = false),
        )

        return MonthlyReport(
            month = month.toString(),
            generatedAtMillis = generatedAt.toEpochMilli(),
            currency = currency,
            overview = overview,
            categories = lines,
            increases = changes.filter { it.delta > 0 }.sortedByDescending { it.delta },
            decreases = changes.filter { it.delta < 0 }.sortedBy { it.delta },
            hasPreviousMonth = hasPrevious,
            history = history,
            insights = InsightGenerator.forMonth(ledger, month, ::name).map { ReportInsight(it.text, it.tone.name) },
            methods = ledger.paymentMethods(single).map { ReportMethod(it.method.name, it.amount.minor, it.pct, it.count) },
            groups = ledger.groups(single).mapNotNull { g ->
                if (!g.amount.isPositive) return@mapNotNull null // refunds outweighed spending: not a "top" group
                val group = g.groupId?.let(groups::get) ?: return@mapNotNull null
                ReportGroup(group.id, group.name, group.icon, group.color, g.amount.minor, g.pct, g.count)
            }.take(TOP_GROUPS),
            daily = ledger.daily(month).map { it.minor },
            sources = sourcesFor(ledger, month),
        )
    }

    /** Top-level categories whose spending rose (or fell) in each of the last three months. Needs 4 months of records. */
    private fun runs(ledger: Ledger, months: List<YearMonth>, name: (Long?) -> String, increasing: Boolean): List<String> {
        if (months.size < RUN + 1) return emptyList()
        val range = MonthRange(months[months.size - RUN - 1], months.last())
        val ids = ledger.categorySpend(range).map { it.categoryId }
        return ledger.categoryByMonth(range, ids).filter { (_, series) ->
            val a = series.map { it.minor }
            if (increasing) a.first() > 0 && a.zipWithNext().all { (x, y) -> y > x } else a.zipWithNext().all { (x, y) -> y < x }
        }.keys.map(name)
    }

    private const val RUN = 3

    /** Counted transactions in [month] with a hash of the fields the report depends on. */
    fun sourcesFor(ledger: Ledger, month: YearMonth): List<ReportSource> =
        ledger.counted.filter { it.attributedMonth == month }.map { ReportSource(it.id, signature(it)) }.sortedBy { it.id }

    /** Items are added only when there are some, so reports saved before bills had items still match. */
    private fun signature(t: Transaction): Int =
        ("${t.amount.minor}|${t.type}|${t.categoryId}|${t.paymentMethod}|${t.occurredAt.atZone(t.zoneId).toLocalDate()}" +
            t.parts().takeIf { t.lines.isNotEmpty() }?.joinToString("") { "|${it.categoryId}=${it.amount.minor}" }.orEmpty()).hashCode()

    /** How many counted transactions in the month were added, removed or changed since the report was made. */
    fun changesSince(report: MonthlyReport, current: List<ReportSource>): Int {
        val before = report.sources.associate { it.id to it.hash }
        val now = current.associate { it.id to it.hash }
        val removed = before.keys.count { it !in now }
        val addedOrChanged = now.count { (id, h) -> before[id] != h }
        return removed + addedOrChanged
    }
}
