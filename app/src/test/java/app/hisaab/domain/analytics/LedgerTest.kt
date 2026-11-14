package app.hisaab.domain.analytics

import app.hisaab.core.model.Category
import app.hisaab.core.model.CategoryKind
import app.hisaab.core.model.Money
import app.hisaab.core.model.MoneyFormat
import app.hisaab.core.model.PaymentMethod
import app.hisaab.core.model.Transaction
import app.hisaab.core.model.TxnStatus
import app.hisaab.core.model.TxnType
import app.hisaab.core.ui.charts.AxisScale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId

class LedgerTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val today = LocalDate.of(2026, 11, 7) // 30-day month, day 7
    private val nov = YearMonth.of(2026, 11)
    private val oct = YearMonth.of(2026, 10)
    private val sep = YearMonth.of(2026, 9)
    private val aug = YearMonth.of(2026, 8)

    private val food = Category(1, "Food & dining", CategoryKind.EXPENSE, icon = "restaurant", color = "ORANGE")
    private val cafes = Category(2, "Cafes", CategoryKind.EXPENSE, parentId = 1, icon = "local_cafe", color = "ORANGE")
    private val travel = Category(3, "Travel", CategoryKind.EXPENSE, icon = "flight", color = "BLUE")
    private val shopping = Category(4, "Shopping", CategoryKind.EXPENSE, icon = "shopping_bag", color = "PINK")
    private val salary = Category(10, "Salary", CategoryKind.INCOME, icon = "work", color = "GREEN")
    private val categories = listOf(food, cafes, travel, shopping, salary)
    private val names = categories.associate { it.id to it.name }
    private val name: (Long?) -> String = { names[it] ?: "Uncategorised" }

    private var nextId = 1L

    /** [rupees] may have paise: 12.5 is not allowed (no floats), so amounts are given in paise via [paise]. */
    private fun txn(
        rupees: Long,
        date: LocalDate,
        type: TxnType = TxnType.EXPENSE,
        category: Long? = if (type == TxnType.INCOME) 10 else 1,
        status: TxnStatus = TxnStatus.VERIFIED,
        method: PaymentMethod = PaymentMethod.UPI,
        attributed: YearMonth? = null,
        paise: Long = 0,
    ): Transaction {
        val at = LocalDateTime.of(date, java.time.LocalTime.NOON).atZone(zone).toInstant()
        return Transaction(
            id = nextId++,
            type = type,
            amount = Money(rupees * 100 + paise),
            categoryId = if (type == TxnType.TRANSFER) null else category,
            accountId = if (type == TxnType.TRANSFER) 1 else null,
            toAccountId = if (type == TxnType.TRANSFER) 2 else null,
            paymentMethod = method,
            occurredAt = at,
            zoneId = zone,
            attributedMonth = attributed ?: YearMonth.from(date),
            status = status,
        )
    }

    private fun d(m: YearMonth, day: Int) = m.atDay(day)
    private fun rs(r: Long) = Money(r * 100)
    private fun ledger(vararg t: Transaction) = Ledger(t.toList(), categories, today)

    // --- totals ---

    @Test fun `only confirmed income, expenses and refunds count`() {
        val l = ledger(
            txn(50_000, d(nov, 1), TxnType.INCOME),
            txn(1_000, d(nov, 2)),
            txn(500, d(nov, 3)),
            txn(200, d(nov, 4), TxnType.REFUND),
            txn(3_000, d(nov, 4), TxnType.TRANSFER),
            txn(999, d(nov, 5), status = TxnStatus.UNVERIFIED),
            txn(777, d(nov, 5), status = TxnStatus.IGNORED),
            txn(444, d(nov, 5), TxnType.EXCLUDED, category = null),
        )
        val s = l.summary(nov)
        assertEquals(rs(1_500), s.spent)
        assertEquals(rs(200), s.refunded)
        assertEquals(rs(1_300), s.netSpent)
        assertEquals(rs(50_000), s.income)
        assertEquals(rs(48_700), s.saved)
        assertEquals(97, s.savingsRatePct) // 97.4% rounds to 97
        assertEquals(4, s.transactionCount)
    }

    @Test fun `savings rate is null without income and negative when spending is higher`() {
        assertNull(ledger(txn(100, d(nov, 1))).summary(nov).savingsRatePct)
        val l = ledger(txn(1_000, d(nov, 1), TxnType.INCOME), txn(1_500, d(nov, 2)))
        assertEquals(-50, l.summary(nov).savingsRatePct)
        assertEquals(rs(-500), l.summary(nov).saved)
    }

    @Test fun `income moved to next month counts in that month`() {
        val l = ledger(txn(60_000, d(oct, 30), TxnType.INCOME, attributed = nov))
        assertEquals(Money.ZERO, l.summary(oct).income)
        assertEquals(rs(60_000), l.summary(nov).income)
    }

    @Test fun `paise are kept exactly`() {
        val l = ledger(txn(10, d(nov, 1), paise = 1), txn(20, d(nov, 1), paise = 2), txn(0, d(nov, 1), paise = 3))
        assertEquals(Money(3006), l.summary(nov).netSpent)
    }

    @Test fun `average daily uses days elapsed in the current month`() {
        val l = ledger(txn(700, d(nov, 2)), txn(3_100, d(oct, 2)))
        assertEquals(rs(100), l.averageDaily(nov)) // 7 days so far
        assertEquals(rs(100), l.averageDaily(oct)) // 31 days
    }

    @Test fun `same point last month counts up to the same day`() {
        val l = ledger(txn(300, d(oct, 5)), txn(900, d(oct, 7)), txn(5_000, d(oct, 20)), txn(100, d(oct, 6), TxnType.REFUND))
        assertEquals(rs(1_100), l.samePointLastMonth())
    }

    // --- breakdowns ---

    @Test fun `category spend rolls subcategories up, nets refunds and drops non-positive categories`() {
        val l = ledger(
            txn(1_000, d(nov, 1), category = 1),
            txn(500, d(nov, 2), category = 2),
            txn(400, d(nov, 2), category = 3),
            txn(600, d(nov, 3), TxnType.REFUND, category = 3),
            txn(300, d(nov, 3), category = 4),
        )
        val spend = l.categorySpend(MonthRange.single(nov))
        assertEquals(listOf(1L, 4L), spend.map { it.categoryId })
        assertEquals(rs(1_500), spend[0].amount)
        assertEquals(2, spend[0].count)
        assertEquals(83, spend[0].pct) // 1500 / 1800
        assertEquals(17, spend[1].pct)
    }

    @Test fun `payment methods and daily spending`() {
        val l = ledger(
            txn(100, d(nov, 1), method = PaymentMethod.UPI),
            txn(300, d(nov, 1), method = PaymentMethod.CREDIT_CARD),
            txn(50, d(nov, 3), method = PaymentMethod.UPI),
            txn(50, d(nov, 3), TxnType.REFUND, method = PaymentMethod.UPI),
        )
        val methods = l.paymentMethods(MonthRange.single(nov))
        assertEquals(listOf(PaymentMethod.CREDIT_CARD, PaymentMethod.UPI), methods.map { it.method })
        assertEquals(rs(100), methods[1].amount)
        assertEquals(75, methods[0].pct)
        val daily = l.daily(nov)
        assertEquals(30, daily.size)
        assertEquals(rs(400), daily[0])
        assertEquals(Money.ZERO, daily[2])
    }

    @Test fun `category by month fills missing months with zero`() {
        val l = ledger(txn(100, d(sep, 1)), txn(200, d(nov, 1)))
        val m = l.categoryByMonth(MonthRange(sep, nov), listOf(1L))
        assertEquals(listOf(rs(100), Money.ZERO, rs(200)), m[1L])
    }

    // --- history ---

    private fun history() = ledger(
        txn(3_000, d(aug, 10), category = 1),
        // September: no food at all (counts as zero)
        txn(800, d(sep, 3), category = 4),
        txn(6_000, d(oct, 12), category = 1),
        txn(2_000, d(oct, 14), category = 3), // travel first used in October
        txn(1_400, d(nov, 2), category = 1),
    )

    @Test fun `historical average counts missing months as zero`() {
        val st = history().categoryStats(1, nov)
        assertEquals(3, st.baselineMonths)
        assertEquals(rs(3_000), st.average) // (3000 + 0 + 6000) / 3
        assertEquals(rs(6_000), st.previousMonth)
        assertEquals(rs(3_000), st.rolling3)
        assertNull(st.rolling6)
        assertNull(st.rolling12)
        assertEquals(MonthAmount(oct, rs(6_000)), st.highest)
        assertEquals(MonthAmount(sep, Money.ZERO), st.lowest)
        assertEquals(7, st.txnsPerMonthTenths) // 2 transactions / 3 months = 0.7
    }

    @Test fun `partial month is compared with the average scaled to days elapsed`() {
        val st = history().categoryStats(1, nov)
        assertTrue(st.isPartial)
        assertEquals(7, st.daysElapsed)
        assertEquals(rs(700), st.comparableAverage) // 3000 × 7/30
        assertEquals(100, st.changeVsAveragePct) // 1400 vs 700
        assertNull(st.changeVsPreviousPct) // never against a whole month
    }

    @Test fun `completed month uses only earlier months as its baseline`() {
        val st = history().categoryStats(1, oct)
        assertFalse(st.isPartial)
        assertEquals(2, st.baselineMonths)
        assertEquals(rs(1_500), st.average)
        assertEquals(300, st.changeVsAveragePct)
        assertEquals(Money.ZERO, st.previousMonth)
        assertNull(st.changeVsPreviousPct) // no positive base
    }

    @Test fun `new category is not compared with months before it existed`() {
        val l = history()
        val st = l.categoryStats(3, nov)
        assertEquals(1, st.baselineMonths) // October only, although data starts in August
        assertEquals(rs(2_000), st.average)
        assertEquals(listOf(oct, nov), st.history.map { it.month })
        val brandNew = l.categoryStats(3, oct)
        assertEquals(0, brandNew.baselineMonths)
        assertNull(brandNew.average)
        assertNull(brandNew.changeVsAveragePct)
    }

    @Test fun `subcategory stats use its own rows, parent includes them`() {
        val l = ledger(txn(100, d(oct, 1), category = 2), txn(900, d(oct, 1), category = 1), txn(50, d(nov, 1), category = 2))
        assertEquals(rs(1_000), l.categoryStats(1, oct).amount)
        assertEquals(rs(100), l.categoryStats(2, oct).amount)
        assertEquals(rs(100), l.categoryStats(2, nov).average)
    }

    @Test fun `no data and no history`() {
        val l = ledger()
        assertFalse(l.hasData)
        assertFalse(l.hasHistory)
        val st = l.totalStats(nov)
        assertEquals(Money.ZERO, st.amount)
        assertNull(st.average)
        assertTrue(st.history.isEmpty())
        assertTrue(l.categorySpend(MonthRange.single(nov)).isEmpty())
    }

    @Test fun `data starting this month has no completed months`() {
        val l = ledger(txn(100, d(nov, 1)))
        assertTrue(l.hasData)
        assertTrue(l.completedMonths.isEmpty())
        assertNull(l.totalStats(nov).average)
    }

    @Test fun `rolling averages use the most recent months`() {
        val months = (1..12).map { nov.minusMonths(it.toLong()) }
        val rows = months.mapIndexed { i, m -> txn((i + 1) * 100L, d(m, 1)) } // Oct = 100, Sep = 200 … Nov last year = 1200
        val st = Ledger(rows, categories, today).totalStats(nov)
        assertEquals(rs(200), st.rolling3) // 100, 200, 300
        assertEquals(rs(350), st.rolling6) // 100..600
        assertEquals(rs(650), st.rolling12) // 100..1200
        assertEquals(12, st.history.size)
    }

    @Test fun `recent months never start before the first record`() {
        assertEquals(MonthRange(aug, nov), history().recentMonths(6)) // data starts in August
        assertEquals(MonthRange(oct, nov), history().recentMonths(2))
        assertEquals(MonthRange.single(nov), ledger().recentMonths(12))
    }

    @Test fun `yearly totals`() {
        val l = ledger(txn(100, LocalDate.of(2025, 12, 1)), txn(200, d(oct, 1)))
        assertEquals(listOf(2025, 2026), l.yearly().map { it.first })
        assertEquals(rs(200), l.yearly()[1].second.netSpent)
    }

    // --- maths and formatting ---

    @Test fun `integer rounding is half away from zero`() {
        assertEquals(3, IntMath.divRound(5, 2))
        assertEquals(-3, IntMath.divRound(-5, 2))
        assertEquals(2, IntMath.divRound(7, 3))
        assertEquals(33, IntMath.percent(1, 3))
        assertEquals(67, IntMath.percent(2, 3))
        assertNull(IntMath.percent(1, 0))
        assertNull(IntMath.change(100, 0))
        assertEquals(-20, IntMath.change(80, 100))
    }

    @Test fun `compact amounts for axes`() {
        assertEquals("₹850", MoneyFormat.compact(rs(850)))
        assertEquals("₹1.2K", MoneyFormat.compact(Money(123_456)))
        assertEquals("₹4.5L", MoneyFormat.compact(rs(4_50_000)))
        assertEquals("₹1L", MoneyFormat.compact(rs(99_960)))
        assertEquals("₹2Cr", MoneyFormat.compact(rs(2_00_00_000)))
        assertEquals("-₹5K", MoneyFormat.compact(rs(-5_000)))
        assertEquals("USD 3.4M", MoneyFormat.compact(Money(3_400_000_00), "USD"))
        assertEquals("₹0", MoneyFormat.compact(Money.ZERO))
    }

    @Test fun `axis scale uses round steps`() {
        assertEquals(AxisScale(500_00, 3), AxisScale.of(123_456)) // ₹1,234.56 → 0, 500, 1000, 1500
        assertEquals(AxisScale(50_00, 2), AxisScale.of(100_00))
        assertEquals(AxisScale(100_00, 4), AxisScale.of(0))
        assertEquals(AxisScale(20_000_00, 4), AxisScale.of(72_000_00))
    }

    // --- insights ---

    @Test fun `without history the dashboard says comparisons come later`() {
        val ins = InsightGenerator.forCurrentMonth(ledger(txn(500, d(nov, 1))), name)
        assertEquals(InsightTone.INFO, ins.first().tone)
        assertTrue(ins.any { it.text == "Food & dining is your largest expense this month (100% of spending)." })
    }

    @Test fun `dashboard pace insights are neutral and use the scaled average`() {
        val ins = InsightGenerator.forCurrentMonth(history(), name)
        val texts = ins.map { it.text }
        assertTrue(texts.toString(), texts.contains("Food & dining: ₹1,400 so far, 100% higher than usual by this point (about ₹700)."))
        assertTrue(texts.none { it.contains("overspent", ignoreCase = true) || it.contains("bad", ignoreCase = true) })
    }

    @Test fun `small changes are not mentioned`() {
        assertFalse(InsightGenerator.significant(rs(1_090), rs(1_000))) // 9%
        assertFalse(InsightGenerator.significant(rs(1_400), rs(1_000))) // 40% but only ₹400
        assertTrue(InsightGenerator.significant(rs(1_500), rs(1_000)))
        assertTrue(InsightGenerator.significant(rs(500), rs(1_000)))
    }

    @Test fun `month review compares with the previous month and the average`() {
        val l = ledger(
            txn(5_000, d(aug, 1), category = 1),
            txn(5_000, d(sep, 1), category = 1),
            txn(10_000, d(sep, 1), TxnType.INCOME),
            txn(6_200, d(oct, 1), category = 1),
            txn(3_000, d(oct, 2), category = 3),
            txn(10_000, d(oct, 1), TxnType.INCOME),
        )
        val texts = InsightGenerator.forMonth(l, oct, name).map { it.text }
        assertTrue(texts.toString(), texts.contains("You spent ₹4,200 (84%) more in October than in September."))
        assertTrue(texts.toString(), texts.contains("Travel: ₹3,000 in October, nothing in September."))
        assertTrue(texts.toString(), texts.contains("Food & dining went up ₹1,200 (24%) from September."))
        assertTrue(texts.toString(), texts.contains("You saved 8% of your income in October, down from 50% in September."))
        assertTrue(texts.toString(), texts.contains("Food & dining was the largest expense in October (67%)."))
    }

    @Test fun `month review warns when history is short`() {
        val l = ledger(txn(1_000, d(sep, 1)), txn(1_000, d(oct, 1)))
        val ins = InsightGenerator.forMonth(l, oct, name)
        assertTrue(ins.any { it.tone == InsightTone.INFO && it.text.startsWith("Only 1 full month") })
        assertTrue(ins.any { it.text == "Your spending in October was about the same as in September." })
    }
}
