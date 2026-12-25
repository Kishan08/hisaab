package app.hisaab.domain.analytics

import app.hisaab.core.model.Category
import app.hisaab.core.model.Money
import app.hisaab.core.model.PaymentMethod
import app.hisaab.core.model.Transaction
import app.hisaab.core.model.TxnStatus
import app.hisaab.core.model.TxnType
import app.hisaab.core.model.investmentIds
import app.hisaab.core.model.parts
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import java.util.Collections
import java.util.IdentityHashMap
import kotlin.math.abs

/** Integer helpers so percentages and averages never go through floating point. */
object IntMath {
    /** [n] / [d] rounded half away from zero. */
    fun divRound(n: Long, d: Long): Long {
        require(d != 0L) { "division by zero" }
        val q = n / d
        val r = n % d
        if (r == 0L) return q
        return if (abs(r) * 2 >= abs(d)) q + (if ((n < 0) == (d < 0)) 1 else -1) else q
    }

    fun ceilDiv(n: Long, d: Long): Long = Math.floorDiv(n + d - 1, d)

    /** [part] as a whole percentage of [whole]; null when [whole] is zero. */
    fun percent(part: Long, whole: Long): Int? =
        if (whole == 0L) null else divRound(Math.multiplyExact(part, 100L), whole).toInt()

    /** Percentage change from [base] to [current]; null when there's no positive base to compare with. */
    fun change(current: Long, base: Long): Int? = if (base <= 0L) null else percent(current - base, base)
}

/** Inclusive range of months. */
data class MonthRange(val from: YearMonth, val to: YearMonth) {
    init {
        require(!from.isAfter(to)) { "from $from is after to $to" }
    }

    val size: Int get() = (ChronoUnit.MONTHS.between(from, to) + 1).toInt()
    val months: List<YearMonth> get() = List(size) { from.plusMonths(it.toLong()) }
    operator fun contains(m: YearMonth): Boolean = !m.isBefore(from) && !m.isAfter(to)

    companion object {
        fun single(month: YearMonth) = MonthRange(month, month)
        fun lastN(n: Int, endingAt: YearMonth) = MonthRange(endingAt.minusMonths(n - 1L), endingAt)
    }
}

data class MonthAmount(val month: YearMonth, val amount: Money)

data class PeriodSummary(
    val range: MonthRange,
    val income: Money,
    val spent: Money,
    val refunded: Money,
    val expenseCount: Int,
    val incomeCount: Int,
    val refundCount: Int,
    /** Put into investment categories (SIP, PPF) after refunds. Not spending; it's part of [saved]. */
    val invested: Money = Money.ZERO,
) {
    /** Spending after refunds. */
    val netSpent: Money get() = spent - refunded
    val saved: Money get() = income - netSpent

    /** Share of income kept, whole percent. Null without income; negative when spending was more than income. */
    val savingsRatePct: Int? get() = if (income.isPositive) IntMath.percent(saved.minor, income.minor) else null
    val transactionCount: Int get() = expenseCount + incomeCount + refundCount
}

data class CategorySpend(
    /** Null for spending with no (or an unknown) category. */
    val categoryId: Long?,
    val amount: Money,
    val count: Int,
    /** Share of all positive category spending in the period. */
    val pct: Int,
)

data class MethodSpend(val method: PaymentMethod, val amount: Money, val count: Int, val pct: Int)

/** Spending of one group in a period. [groupId] null is everything not in a group, so the rows add up to the total. */
data class GroupSpend(val groupId: Long?, val amount: Money, val count: Int, val pct: Int)

/**
 * Spending statistics for one month, against the completed months before it.
 * A current (incomplete) month is compared with the average scaled to the days elapsed, never with a full month.
 */
data class SpendStats(
    val month: YearMonth,
    val isPartial: Boolean,
    val daysElapsed: Int,
    val daysInMonth: Int,
    /** Spending in [month]; month-to-date when [isPartial]. */
    val amount: Money,
    val count: Int,
    /** Null when the previous month is before the history starts. */
    val previousMonth: Money?,
    /** Completed months the average is based on (missing months inside the range count as zero). */
    val baselineMonths: Int,
    val average: Money?,
    /** [average] scaled to [daysElapsed] for a partial month; the same as [average] otherwise. */
    val comparableAverage: Money?,
    val changeVsAveragePct: Int?,
    /** Completed months only; a partial month isn't compared with a whole previous month. */
    val changeVsPreviousPct: Int?,
    val rolling3: Money?,
    val rolling6: Money?,
    val rolling12: Money?,
    val highest: MonthAmount?,
    val lowest: MonthAmount?,
    /** Average number of spending transactions per baseline month, in tenths (42 = 4.2). */
    val txnsPerMonthTenths: Int?,
    /** Up to 12 months ending at [month], starting no earlier than the first month with data. */
    val history: List<MonthAmount>,
)

/**
 * The analytics engine. Built from a snapshot of transactions; all figures are confirmed totals:
 * only VERIFIED income, expenses and refunds count. Transfers, "not counted", unconfirmed and ignored rows never do.
 * Spending is expenses minus refunds. Months are attributed months (income can be moved to the next month).
 */
class Ledger(transactions: List<Transaction>, categories: List<Category>, val today: LocalDate) {
    val currentMonth: YearMonth = YearMonth.from(today)
    val lastCompletedMonth: YearMonth = currentMonth.minusMonths(1)

    private val categoryById = categories.associateBy { it.id }
    val counted: List<Transaction> = transactions.filter { it.status == TxnStatus.VERIFIED && it.type in COUNTED }
    private val byMonth: Map<YearMonth, List<Transaction>> = counted.groupBy { it.attributedMonth }

    /** First month with any counted transaction. */
    val firstMonth: YearMonth? = byMonth.keys.minOrNull()

    /** Completed months from the first month with data up to last month. */
    val completedMonths: List<YearMonth> =
        firstMonth?.takeIf { !it.isAfter(lastCompletedMonth) }?.let { MonthRange(it, lastCompletedMonth).months } ?: emptyList()

    val hasData: Boolean get() = counted.isNotEmpty()
    val hasHistory: Boolean get() = completedMonths.isNotEmpty()

    private val investmentIds: Set<Long> = categories.investmentIds()

    /** [of] split by category (see [parts]); every other figure than its category share counts [of] once. */
    private class Part(val of: Transaction, val share: Transaction)

    private fun split(rows: List<Transaction>) = rows.flatMap { t -> t.parts().map { Part(t, it) } }

    /** Distinct transactions, by identity: two equal ones are still two. */
    private fun count(parts: List<Part>, type: TxnType = TxnType.EXPENSE): Int =
        parts.mapNotNullTo(Collections.newSetFromMap(IdentityHashMap())) { p -> p.of.takeIf { it.type == type } }.size

    /** Expenses and refunds outside investment categories: what "spending" means everywhere. */
    private fun isSpend(t: Transaction) = isOutgoing(t) && t.categoryId !in investmentIds
    private fun isInvested(t: Transaction) = isOutgoing(t) && t.categoryId in investmentIds
    private fun isOutgoing(t: Transaction) = t.type == TxnType.EXPENSE || t.type == TxnType.REFUND

    private val outgoing = split(counted.filter(::isOutgoing))
    private val spending = outgoing.filter { isSpend(it.share) }
    private val spendByMonth: Map<YearMonth, Long> = spending.groupBy { it.of.attributedMonth }.mapValues { (_, l) -> l.sumOf { signed(it.share) } }
    private val expenseCountByMonth: Map<YearMonth, Int> = spending.groupBy { it.of.attributedMonth }.mapValues { (_, l) -> count(l) }

    /** Spending per category per month: own rows, and rolled up to the top-level category. */
    // Investments get series too, so their category page works; category breakdowns leave them out.
    private val ownSeries: Map<Long?, Series> = seriesBy { it.categoryId }
    private val rootSeries: Map<Long?, Series> = seriesBy { rootCategoryId(it.categoryId) }

    private class Series(val amounts: Map<YearMonth, Long>, val counts: Map<YearMonth, Int>) {
        val firstUse: YearMonth? = amounts.keys.minOrNull()
        fun amount(m: YearMonth) = amounts[m] ?: 0L
        fun count(m: YearMonth) = counts[m] ?: 0
    }

    private fun seriesBy(key: (Transaction) -> Long?): Map<Long?, Series> =
        outgoing.groupBy { key(it.share) }.mapValues { (_, list) ->
            val byM = list.groupBy { it.of.attributedMonth }
            Series(byM.mapValues { (_, l) -> l.sumOf { signed(it.share) } }, byM.mapValues { (_, l) -> count(l) })
        }

    /** A subcategory's spending counts towards its parent in roll-ups. */
    fun rootCategoryId(id: Long?): Long? {
        val c = id?.let(categoryById::get) ?: return id
        return c.parentId?.takeIf { it in categoryById } ?: c.id
    }

    fun isRoot(id: Long?): Boolean = id == null || categoryById[id]?.parentId == null

    // --- totals ---

    fun summary(range: MonthRange): PeriodSummary {
        val all = split(range.months.flatMap { byMonth[it].orEmpty() })
        val rows = all.filterNot { isInvested(it.share) }
        fun total(type: TxnType) = Money(rows.filter { it.of.type == type }.sumOf { it.share.amount.minor })
        return PeriodSummary(
            range = range,
            income = total(TxnType.INCOME),
            spent = total(TxnType.EXPENSE),
            refunded = total(TxnType.REFUND),
            expenseCount = count(rows, TxnType.EXPENSE),
            incomeCount = count(rows, TxnType.INCOME),
            refundCount = count(rows, TxnType.REFUND),
            invested = Money(all.filter { isInvested(it.share) }.sumOf { signed(it.share) }),
        )
    }

    fun summary(month: YearMonth): PeriodSummary = summary(MonthRange.single(month))

    fun monthly(range: MonthRange): List<PeriodSummary> = range.months.map { summary(it) }

    /**
     * The last [n] months up to this month, but not starting before the first record: months before anyone used the
     * app aren't "₹0 months". Always contains at least the current month.
     */
    fun recentMonths(n: Int): MonthRange {
        val wanted = MonthRange.lastN(n, currentMonth)
        val first = firstMonth?.takeIf { !it.isAfter(currentMonth) } ?: currentMonth
        return MonthRange(maxOf(wanted.from, first), currentMonth)
    }

    /** Calendar years from the first year with data to this year (at most [max], most recent last). */
    fun yearly(max: Int = 5): List<Pair<Int, PeriodSummary>> {
        val first = firstMonth?.year ?: currentMonth.year
        return (maxOf(first, currentMonth.year - max + 1)..currentMonth.year).map { y ->
            y to summary(MonthRange(YearMonth.of(y, 1), YearMonth.of(y, 12)))
        }
    }

    /** Days counted for a daily average: days elapsed for the current month, all days otherwise. */
    fun daysCounted(month: YearMonth): Int = when {
        month == currentMonth -> today.dayOfMonth
        month.isAfter(currentMonth) -> 0
        else -> month.lengthOfMonth()
    }

    fun averageDaily(month: YearMonth): Money? {
        val days = daysCounted(month).takeIf { it > 0 } ?: return null
        return Money(IntMath.divRound(summary(month).netSpent.minor, days.toLong()))
    }

    /** Spending in last month up to the same day of the month as today, for a fair "so far" comparison. */
    fun samePointLastMonth(): Money {
        val prev = lastCompletedMonth
        val lastDay = minOf(today.dayOfMonth, prev.lengthOfMonth())
        return Money(
            byMonth[prev].orEmpty().flatMap { it.parts() }
                .filter { isSpend(it) && it.localDate().let { d -> YearMonth.from(d) != prev || d.dayOfMonth <= lastDay } }
                .sumOf(::signed),
        )
    }

    // --- breakdowns ---

    /** Spending per top-level category, largest first. Categories with no net spending are left out. */
    fun categorySpend(range: MonthRange): List<CategorySpend> {
        val rows = rootSeries.filterKeys { it !in investmentIds }.mapNotNull { (id, s) ->
            val amount = range.months.sumOf(s::amount)
            if (amount <= 0) null else Triple(id, amount, range.months.sumOf(s::count))
        }
        val total = rows.sumOf { it.second }
        return rows.sortedByDescending { it.second }
            .map { (id, amount, count) -> CategorySpend(id, Money(amount), count, IntMath.percent(amount, total) ?: 0) }
    }

    /**
     * Spending per group, largest first, with everything not in a group as the null row. Unlike categories, a group
     * whose refunds outweigh its spending this period is kept (as a negative row), so the rows always add up to
     * [PeriodSummary.netSpent]: groups split the total another way, they never add to it.
     */
    fun groups(range: MonthRange): List<GroupSpend> =
        spendBy(range, keepNegative = true) { it.groupId }.map { (g, amount, count, pct) -> GroupSpend(g, Money(amount), count, pct) }

    /** Spending per payment method, largest first. Methods with no net spending are left out. */
    fun paymentMethods(range: MonthRange): List<MethodSpend> =
        spendBy(range, keepNegative = false) { it.paymentMethod }.map { (m, amount, count, pct) -> MethodSpend(m, Money(amount), count, pct) }

    private data class SpendRow<K>(val key: K, val amount: Long, val count: Int, val pct: Int)

    /** Net spending (expenses minus refunds) in [range] split by [key], largest first, with each row's share. */
    private fun <K> spendBy(range: MonthRange, keepNegative: Boolean, key: (Transaction) -> K): List<SpendRow<K>> {
        val rows = split(range.months.flatMap { byMonth[it].orEmpty() })
            .filter { isSpend(it.share) }
            .groupBy { key(it.of) }
            .map { (k, l) -> Triple(k, l.sumOf { signed(it.share) }, count(l)) }
            .filter { (_, amount, _) -> amount > 0 || (keepNegative && amount != 0L) }
        val total = rows.sumOf { maxOf(it.second, 0L) }
        return rows.sortedByDescending { it.second }
            .map { (k, amount, count) -> SpendRow(k, amount, count, IntMath.percent(maxOf(amount, 0L), total) ?: 0) }
    }

    /** Spending per day of [month] (index 0 is the 1st), by the day it happened. */
    fun daily(month: YearMonth): List<Money> {
        val days = LongArray(month.lengthOfMonth())
        byMonth[month].orEmpty().flatMap { it.parts() }.filter(::isSpend).forEach { t ->
            val d = t.localDate()
            if (YearMonth.from(d) == month) days[d.dayOfMonth - 1] += signed(t)
        }
        return days.map(::Money)
    }

    /** Per-month spending of top-level [categoryIds] (missing months are zero). */
    fun categoryByMonth(range: MonthRange, categoryIds: List<Long?>): Map<Long?, List<Money>> =
        categoryIds.associateWith { id -> range.months.map { m -> Money(rootSeries[id]?.amount(m) ?: 0L) } }

    // --- history ---

    /** Total spending in [month] against previous completed months. */
    fun totalStats(month: YearMonth): SpendStats =
        stats(month, firstMonth, { spendByMonth[it] ?: 0L }, { expenseCountByMonth[it] ?: 0 })

    /**
     * One category in [month]. A top-level category includes its subcategories. Months before the category was
     * first used aren't part of its history (so a new category isn't compared with months it didn't exist).
     */
    fun categoryStats(categoryId: Long?, month: YearMonth): SpendStats {
        val s = if (isRoot(categoryId)) rootSeries[categoryId] else ownSeries[categoryId]
        val first = s?.firstUse?.let { f -> firstMonth?.let { maxOf(it, f) } ?: f }
        return stats(month, first, { s?.amount(it) ?: 0L }, { s?.count(it) ?: 0 })
    }

    private fun stats(month: YearMonth, first: YearMonth?, amountIn: (YearMonth) -> Long, countIn: (YearMonth) -> Int): SpendStats {
        val partial = month == currentMonth
        val len = month.lengthOfMonth()
        val elapsed = if (partial) today.dayOfMonth else len
        val baseline = if (first == null) emptyList() else completedMonths.filter { it.isBefore(month) && !it.isBefore(first) }
        val amount = amountIn(month)

        fun avgOf(months: List<YearMonth>): Money? =
            months.takeIf { it.isNotEmpty() }?.let { Money(IntMath.divRound(it.sumOf(amountIn), it.size.toLong())) }

        val average = avgOf(baseline)
        val comparable = average?.let { if (partial) Money(IntMath.divRound(it.minor * elapsed, len.toLong())) else it }
        val prevMonth = month.minusMonths(1)
        val previous = if (first != null && prevMonth in baseline) Money(amountIn(prevMonth)) else null
        fun rolling(n: Int) = if (baseline.size >= n) avgOf(baseline.takeLast(n)) else null

        return SpendStats(
            month = month,
            isPartial = partial,
            daysElapsed = elapsed,
            daysInMonth = len,
            amount = Money(amount),
            count = countIn(month),
            previousMonth = previous,
            baselineMonths = baseline.size,
            average = average,
            comparableAverage = comparable,
            changeVsAveragePct = comparable?.let { IntMath.change(amount, it.minor) },
            changeVsPreviousPct = if (partial) null else previous?.let { IntMath.change(amount, it.minor) },
            rolling3 = rolling(3),
            rolling6 = rolling(6),
            rolling12 = rolling(12),
            // Ties go to the most recent month.
            highest = baseline.asReversed().maxByOrNull(amountIn)?.let { MonthAmount(it, Money(amountIn(it))) },
            lowest = baseline.asReversed().minByOrNull(amountIn)?.let { MonthAmount(it, Money(amountIn(it))) },
            txnsPerMonthTenths = baseline.takeIf { it.isNotEmpty() }?.let { IntMath.divRound(it.sumOf(countIn).toLong() * 10, it.size.toLong()).toInt() },
            history = MonthRange.lastN(12, month).months
                .filter { first != null && !it.isBefore(first) }
                .map { MonthAmount(it, Money(amountIn(it))) },
        )
    }

    private fun signed(t: Transaction): Long = if (t.type == TxnType.REFUND) -t.amount.minor else t.amount.minor

    private fun Transaction.localDate(): LocalDate = occurredAt.atZone(zoneId).toLocalDate()

    companion object {
        private val COUNTED = setOf(TxnType.EXPENSE, TxnType.INCOME, TxnType.REFUND)
    }
}
