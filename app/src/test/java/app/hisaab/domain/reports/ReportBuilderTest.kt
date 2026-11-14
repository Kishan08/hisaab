package app.hisaab.domain.reports

import app.hisaab.core.model.Category
import app.hisaab.core.model.CategoryKind
import app.hisaab.core.model.Money
import app.hisaab.core.model.Transaction
import app.hisaab.core.model.TxnStatus
import app.hisaab.core.model.TxnType
import app.hisaab.domain.analytics.Ledger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId

class ReportBuilderTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val today = LocalDate.of(2026, 11, 7)
    private val food = Category(1, "Food & dining", CategoryKind.EXPENSE, icon = "restaurant", color = "ORANGE")
    private val travel = Category(3, "Transport", CategoryKind.EXPENSE, icon = "flight", color = "BLUE")
    private val shopping = Category(4, "Shopping", CategoryKind.EXPENSE, icon = "shopping_bag", color = "PINK")
    private val salary = Category(10, "Salary", CategoryKind.INCOME, icon = "work", color = "GREEN")
    private val cats = listOf(food, travel, shopping, salary)
    private val catMap = cats.associateBy { it.id }
    private var nextId = 1L
    private val oct = YearMonth.of(2026, 10)

    private fun t(rupees: Long, m: YearMonth, day: Int = 5, cat: Long = 1, type: TxnType = TxnType.EXPENSE, status: TxnStatus = TxnStatus.VERIFIED) =
        Transaction(
            id = nextId++, type = type, amount = Money(rupees * 100), categoryId = cat,
            occurredAt = m.atDay(day).atTime(LocalTime.NOON).atZone(zone).toInstant(), zoneId = zone, status = status,
        )

    private fun build(rows: List<Transaction>, month: YearMonth = oct) =
        ReportBuilder.build(Ledger(rows, cats, today), month, catMap, "INR", Instant.parse("2026-11-01T03:30:00Z"))

    @Test fun `overview, categories and changes against the previous month`() {
        val sep = YearMonth.of(2026, 9)
        val r = build(
            listOf(
                t(5_000, sep), t(3_000, sep, cat = 3),
                t(6_200, oct), t(2_400, oct, cat = 3), t(800, oct, cat = 4),
                t(50_000, oct, cat = 10, type = TxnType.INCOME),
                t(9_999, oct, status = TxnStatus.UNVERIFIED), // never counted
            ),
        )
        assertEquals(50_000_00, r.overview.income)
        assertEquals(9_400_00, r.overview.netSpent)
        assertEquals(81, r.overview.savingsRatePct)
        assertEquals(4, r.overview.transactionCount)
        assertEquals(30_323L, r.overview.averageDaily)
        assertEquals(listOf("Food & dining", "Transport", "Shopping"), r.categories.map { it.name })
        val f = r.categories.first()
        assertEquals(5_000_00L, f.previous)
        assertEquals(24, f.changeVsPreviousPct)
        // Spec example: food up ₹1,200 (24%), transport down ₹600 (20%), shopping new.
        assertEquals(listOf("Food & dining", "Shopping"), r.increases.map { it.name })
        assertEquals(1_200_00, r.increases[0].delta)
        assertNull(r.increases[1].pct)
        assertEquals("Transport", r.decreases.single().name)
        assertEquals(-20, r.decreases.single().pct)
        assertTrue(r.hasPreviousMonth)
        assertFalse(r.history.enoughHistory) // one month before October
        assertEquals(listOf("2026-09", "2026-10"), r.history.trend.map { it.month })
        assertEquals("2026-10", r.history.highest!!.month)
        assertEquals(4, r.sources.size)
    }

    @Test fun `history, highest and lowest, consistent increases and long term trend`() {
        val rows = mutableListOf<Transaction>()
        // May..Oct: food rises from July; transport falls.
        val food = listOf(4_000L, 3_000, 3_500, 4_000, 4_500, 5_000)
        val trans = listOf(3_000L, 3_000, 2_800, 2_500, 2_000, 1_000)
        (0 until 6).forEach { i ->
            val m = YearMonth.of(2026, 5 + i)
            rows += t(food[i], m)
            rows += t(trans[i], m, cat = 3)
        }
        val r = build(rows)
        val h = r.history
        assertEquals(5, h.baselineMonths)
        assertTrue(h.enoughHistory)
        assertEquals("2026-05", h.highest!!.month) // 7,000
        assertEquals("2026-10", h.lowest!!.month) // 6,000, tied with June: the most recent wins
        assertEquals(listOf("Food & dining"), h.consistentIncreases)
        assertEquals(listOf("Transport"), h.consistentDecreases)
        // Aug–Oct 6,500+6,500+6,000 vs May–Jul 7,000+6,000+6,300.
        assertEquals(-2, h.longTermChangePct) // -1.55% rounds away from zero
        assertEquals(2_660_00L, r.categories.first { it.name == "Transport" }.average) // May–Sep
    }

    @Test fun `first month has nothing to compare with`() {
        val r = build(listOf(t(1_000, oct)))
        assertFalse(r.hasPreviousMonth)
        assertTrue(r.increases.isEmpty())
        assertEquals(0, r.history.baselineMonths)
        assertNull(r.history.highest)
        assertNull(r.categories.single().previous)
    }

    @Test fun `snapshot survives json and keeps names when categories are renamed later`() {
        val r = build(listOf(t(1_000, oct)))
        val back = MonthlyReport.decode(r.encode())
        assertEquals(r, back)
        assertEquals("Food & dining", back.categories.single().name)
    }

    @Test fun `changes since counts added, removed and edited transactions`() {
        val a = t(1_000, oct)
        val b = t(2_000, oct)
        val r = build(listOf(a, b))
        val now = Ledger(listOf(a.copy(amount = Money(1_500_00)), t(300, oct)), cats, today)
        // a edited, b deleted, one added.
        assertEquals(3, ReportBuilder.changesSince(r, ReportBuilder.sourcesFor(now, oct)))
        // A note edit doesn't change anything the report shows.
        val same = Ledger(listOf(a.copy(notes = "lunch"), b), cats, today)
        assertEquals(0, ReportBuilder.changesSince(r, ReportBuilder.sourcesFor(same, oct)))
        // Confirming an unconfirmed row in the month counts as a change.
        val confirmed = Ledger(listOf(a, b, t(10, oct, status = TxnStatus.VERIFIED)), cats, today)
        assertEquals(1, ReportBuilder.changesSince(r, ReportBuilder.sourcesFor(confirmed, oct)))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `current month can't be reported`() {
        build(listOf(t(1_000, YearMonth.of(2026, 11))), YearMonth.of(2026, 11))
    }

    @Test fun `csv has one header and quoted, injection-safe text`() {
        val r = build(listOf(t(1_234, oct, cat = 1)))
        val csv = ReportCsv.write(r.copy(insights = listOf(ReportInsight("=HYPERLINK(\"x\"), more", "INFO"))))
        val lines = csv.trimEnd().split("\r\n")
        assertEquals(ReportCsv.HEADER.joinToString(","), lines.first())
        assertTrue(lines.any { it.startsWith("overview,Total spending (after refunds),1234.00,") })
        assertTrue(lines.any { it.startsWith("category,Food & dining,1234.00,100,1,") })
        assertTrue(lines.last(), lines.last() == "insight,\"'=HYPERLINK(\"\"x\"\"), more\",,,,,,,")
        assertEquals("-12.50", ReportCsv.cell("-12.50"))
        assertEquals("'-cmd", ReportCsv.cell("-cmd"))
        lines.forEach { assertEquals(it, 9, splitCsv(it).size) }
    }

    private fun splitCsv(line: String): List<String> {
        val out = mutableListOf<String>()
        val cur = StringBuilder()
        var q = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                q && c == '"' && i + 1 < line.length && line[i + 1] == '"' -> { cur.append('"'); i++ }
                c == '"' -> q = !q
                c == ',' && !q -> { out += cur.toString(); cur.clear() }
                else -> cur.append(c)
            }
            i++
        }
        out += cur.toString()
        return out
    }
}
