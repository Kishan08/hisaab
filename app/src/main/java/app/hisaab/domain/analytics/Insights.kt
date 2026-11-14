package app.hisaab.domain.analytics

import app.hisaab.core.model.Money
import app.hisaab.core.model.MoneyFormat
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs

/** UP/DOWN say which way a number moved, not whether that's good or bad. */
enum class InsightTone { UP, DOWN, NEUTRAL, INFO }

data class Insight(
    val text: String,
    val tone: InsightTone,
    val categoryId: Long? = null,
    val month: YearMonth? = null,
)

/**
 * Observations from a fixed set of templates. Wording is neutral: spending more is "higher" or "went up",
 * never "overspent". Changes are only mentioned when they are at least [MIN_PCT]% and [MIN_AMOUNT].
 */
object InsightGenerator {
    const val MIN_PCT = 10
    val MIN_AMOUNT = Money(500_00)

    /** Before this day of the month, "so far" comparisons are too noisy to mention. */
    const val MIN_DAY_FOR_PACE = 5

    fun significant(current: Money, base: Money): Boolean {
        val pct = IntMath.change(current.minor, base.minor) ?: return false
        return abs(current.minor - base.minor) >= MIN_AMOUNT.minor && abs(pct) >= MIN_PCT
    }

    /** For the dashboard: how this month is going, plus a look back at last month. */
    fun forCurrentMonth(ledger: Ledger, name: (Long?) -> String, limit: Int = 5): List<Insight> {
        val month = ledger.currentMonth
        val out = mutableListOf<Insight>()
        val spend = ledger.categorySpend(MonthRange.single(month))

        if (!ledger.hasHistory) {
            out += Insight("Comparisons with your usual spending start after your first full month of records.", InsightTone.INFO)
        }

        spend.firstOrNull()?.let { top ->
            out += Insight("${name(top.categoryId)} is your largest expense this month (${top.pct}% of spending).", InsightTone.NEUTRAL, top.categoryId)
        }
        if (spend.size >= 4) {
            val third = spend[2]
            out += Insight("${name(third.categoryId)} is your third-largest expense this month.", InsightTone.NEUTRAL, third.categoryId)
        }

        if (ledger.hasHistory && ledger.today.dayOfMonth >= MIN_DAY_FOR_PACE) {
            val total = ledger.totalStats(month)
            val usual = total.comparableAverage
            if (usual != null && usual.isPositive) {
                val pct = IntMath.change(total.amount.minor, usual.minor)!!
                out += if (significant(total.amount, usual)) {
                    Insight(
                        "So far this month you've spent ${abs(pct)}% ${if (pct > 0) "more" else "less"} than usual for this point in the month.",
                        if (pct > 0) InsightTone.UP else InsightTone.DOWN,
                    )
                } else {
                    Insight("Your spending so far is close to usual for this point in the month.", InsightTone.NEUTRAL)
                }
            }
            spend.mapNotNull { s ->
                val st = ledger.categoryStats(s.categoryId, month)
                val base = st.comparableAverage ?: return@mapNotNull null
                if (!significant(st.amount, base)) null else Triple(s.categoryId, st, base)
            }.sortedByDescending { (_, st, base) -> abs(st.amount.minor - base.minor) }.take(2).forEach { (id, st, base) ->
                val pct = IntMath.change(st.amount.minor, base.minor)!!
                out += Insight(
                    "${name(id)}: ${rupees(st.amount)} so far, ${abs(pct)}% ${if (pct > 0) "higher" else "lower"} than usual by this point (about ${rupees(base)}).",
                    if (pct > 0) InsightTone.UP else InsightTone.DOWN,
                    id,
                )
            }
        }

        val last = ledger.lastCompletedMonth
        if (last in ledger.completedMonths) out += forMonth(ledger, last, name, includeLargest = false).filter { it.tone != InsightTone.INFO }.take(2)
        return out.distinctBy { it.text }.take(limit)
    }

    /** For a completed month (month detail, reports): changes from the previous month and from the average. */
    fun forMonth(ledger: Ledger, month: YearMonth, name: (Long?) -> String, includeLargest: Boolean = true): List<Insight> {
        val out = mutableListOf<Insight>()
        val mName = monthName(month, ledger.currentMonth)
        val total = ledger.totalStats(month)
        val prevName = monthName(month.minusMonths(1), ledger.currentMonth)

        total.previousMonth?.let { prev ->
            val diff = total.amount - prev
            out += if (significant(total.amount, prev)) {
                val pct = IntMath.change(total.amount.minor, prev.minor)!!
                Insight(
                    "You spent ${rupees(if (diff.isNegative) -diff else diff)} (${abs(pct)}%) ${if (diff.isNegative) "less" else "more"} in $mName than in $prevName.",
                    if (diff.isNegative) InsightTone.DOWN else InsightTone.UP,
                    month = month,
                )
            } else {
                Insight("Your spending in $mName was about the same as in $prevName.", InsightTone.NEUTRAL, month = month)
            }
        }

        val now = ledger.summary(month)
        val before = ledger.summary(month.minusMonths(1))
        val rate = now.savingsRatePct
        val prevRate = before.savingsRatePct.takeIf { month.minusMonths(1) in ledger.completedMonths }
        if (rate != null) {
            out += when {
                rate < 0 -> Insight("Spending in $mName was ${rupees(-now.saved)} more than income.", InsightTone.NEUTRAL, month = month)
                prevRate != null && abs(rate - prevRate) >= 5 ->
                    Insight(
                        "You saved $rate% of your income in $mName, ${if (rate > prevRate) "up" else "down"} from $prevRate% in $prevName.",
                        if (rate > prevRate) InsightTone.UP else InsightTone.DOWN,
                        month = month,
                    )
                else -> Insight("You saved $rate% of your income in $mName.", InsightTone.NEUTRAL, month = month)
            }
        }

        val spend = ledger.categorySpend(MonthRange.single(month))
        val ids = (spend.map { it.categoryId } + ledger.categorySpend(MonthRange.single(month.minusMonths(1))).map { it.categoryId }).distinct()
        ids.mapNotNull { id ->
            val st = ledger.categoryStats(id, month)
            // A category first used this month has no history, but last month still counts as "nothing".
            val prev = st.previousMonth ?: Money.ZERO.takeIf { month.minusMonths(1) in ledger.completedMonths } ?: return@mapNotNull null
            val cur = st.amount
            when {
                prev.minor <= 0 && cur >= MIN_AMOUNT -> id to "${name(id)}: ${rupees(cur)} in $mName, nothing in $prevName."
                prev.minor > 0 && significant(cur, prev) -> {
                    val diff = cur - prev
                    val pct = IntMath.change(cur.minor, prev.minor)!!
                    id to "${name(id)} went ${if (diff.isNegative) "down" else "up"} ${rupees(if (diff.isNegative) -diff else diff)} (${abs(pct)}%) from $prevName."
                }
                else -> null
            }?.let { (cid, text) -> Triple(cid, text, abs(cur.minor - prev.minor)) }
        }.sortedByDescending { it.third }.take(2).forEach { (id, text, _) ->
            val up = ledger.categoryStats(id, month).let { it.amount > (it.previousMonth ?: Money.ZERO) }
            out += Insight(text, if (up) InsightTone.UP else InsightTone.DOWN, id, month)
        }

        spend.mapNotNull { s ->
            val st = ledger.categoryStats(s.categoryId, month)
            val avg = st.average ?: return@mapNotNull null
            if (st.baselineMonths < 2 || !significant(st.amount, avg)) null else Triple(s.categoryId, st, avg)
        }.sortedByDescending { (_, st, avg) -> abs(st.amount.minor - avg.minor) }.firstOrNull()?.let { (id, st, avg) ->
            val pct = IntMath.change(st.amount.minor, avg.minor)!!
            out += Insight(
                "${name(id)} was ${abs(pct)}% ${if (pct > 0) "above" else "below"} your ${st.baselineMonths}-month average of ${rupees(avg)}.",
                if (pct > 0) InsightTone.UP else InsightTone.DOWN,
                id,
                month,
            )
        }

        if (includeLargest) {
            spend.firstOrNull()?.let { top ->
                out += Insight("${name(top.categoryId)} was the largest expense in $mName (${top.pct}%).", InsightTone.NEUTRAL, top.categoryId, month)
            }
        }
        if (total.baselineMonths < 2) {
            out += Insight(
                when (total.baselineMonths) {
                    0 -> "There are no full months of records before $mName, so there's no average to compare with yet."
                    else -> "Only 1 full month of records before $mName, so comparisons with your average may not mean much yet."
                },
                InsightTone.INFO,
                month = month,
            )
        }
        return out.distinctBy { it.text }
    }

    /** Whole rupees for readable sentences ("₹1,200"). */
    fun rupees(m: Money): String = MoneyFormat.format(Money(IntMath.divRound(m.minor, 100) * 100))

    fun monthName(m: YearMonth, current: YearMonth): String {
        val n = m.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH)
        return if (m.year == current.year) n else "$n ${m.year}"
    }
}
