package app.hisaab.domain.analytics

import app.hisaab.core.model.BillLine
import app.hisaab.core.model.BillLineKind
import app.hisaab.core.model.Category
import app.hisaab.core.model.CategoryKind
import app.hisaab.core.model.Money
import app.hisaab.core.model.Transaction
import app.hisaab.core.model.TxnType
import app.hisaab.core.model.parts
import app.hisaab.core.model.within
import app.hisaab.domain.reports.ReportBuilder
import app.hisaab.domain.transactions.Totals
import app.hisaab.domain.transactions.TransactionFilter
import app.hisaab.domain.transactions.TransactionQuery
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** A bill whose items belong to different categories. */
class BillPartsTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val today = LocalDate.of(2026, 12, 25)
    private val day = LocalDate.of(2026, 11, 10)
    private val cats = listOf(
        Category(1, "Groceries", CategoryKind.EXPENSE, icon = "x", color = "BLUE"),
        Category(2, "Household", CategoryKind.EXPENSE, icon = "x", color = "BLUE"),
        Category(3, "Vegetables", CategoryKind.EXPENSE, parentId = 1, icon = "x", color = "BLUE"),
        Category(4, "SIP", CategoryKind.EXPENSE, icon = "x", color = "BLUE", isInvestment = true),
    )
    private val lines = listOf(
        BillLine("Rice", Money(30_000)),
        BillLine("Tomato", Money(10_000), categoryId = 3),
        BillLine("Mop", Money(50_000), categoryId = 2),
        BillLine("Discount", Money(-5_000), BillLineKind.CHARGE),
    )
    private val bill = Transaction(
        id = 1, type = TxnType.EXPENSE, amount = Money(90_000), categoryId = 1,
        occurredAt = day.atTime(12, 0).atZone(zone).toInstant(), zoneId = zone, lines = lines,
    )
    private val ledger = Ledger(listOf(bill), cats, today)
    private val november = MonthRange.single(java.time.YearMonth.of(2026, 11))

    @Test fun `parts always add up to the amount, with the rest in the main category`() {
        assertEquals(listOf(1L to 30_000L, 3L to 10_000L, 2L to 50_000L), bill.parts().map { it.categoryId to it.amount.minor })
        val short = bill.copy(amount = Money(70_000))
        assertEquals(70_000L, short.parts().sumOf { it.amount.minor })
        val plain = bill.copy(lines = emptyList())
        assertEquals(listOf(plain), plain.parts())
        assertEquals(Money(40_000), bill.within(setOf(1, 3))?.amount)
        assertNull(bill.within(setOf(4)))
    }

    @Test fun `each item counts in its category, the bill counts once, and the total is what was paid`() {
        val s = ledger.summary(november)
        assertEquals(Money(90_000), s.spent)
        assertEquals(1, s.expenseCount)
        val spend = ledger.categorySpend(november).associate { it.categoryId to (it.amount.minor to it.count) }
        // Rice, tomatoes and the discount are one bill in Groceries.
        assertEquals(mapOf(2L to (50_000L to 1), 1L to (40_000L to 1)), spend)
        assertEquals(Money(90_000), ledger.paymentMethods(november).single().amount)
        assertEquals(1, ledger.paymentMethods(november).single().count)
        assertEquals(90_000L, ledger.daily(november.from)[9].minor)
        assertEquals(1, ledger.totalStats(november.from).count)
    }

    @Test fun `an investment item is saving, not spending`() {
        val mixed = bill.copy(lines = listOf(BillLine("Fund", Money(20_000), categoryId = 4)))
        val s = Ledger(listOf(mixed), cats, today).summary(november)
        assertEquals(Money(70_000), s.spent)
        assertEquals(Money(20_000), s.invested)
        val t = Totals.of(listOf(mixed), setOf(4L))
        assertEquals(Money(70_000), t.spent)
        assertEquals(Money(20_000), t.invested)
    }

    @Test fun `search finds items, and a category filter finds bills with such an item`() {
        fun found(f: TransactionFilter) = TransactionQuery.apply(listOf(bill), f, cats, november.from, bill.occurredAt).size
        assertEquals(1, found(TransactionFilter(query = "tomato")))
        assertEquals(1, found(TransactionFilter(query = "household")))
        assertEquals(1, found(TransactionFilter(categoryIds = setOf(2))))
        assertEquals(0, found(TransactionFilter(categoryIds = setOf(4))))
    }

    @Test fun `moving an item to another category makes the month's report out of date`() {
        fun hash(t: Transaction) = ReportBuilder.sourcesFor(Ledger(listOf(t), cats, today), november.from).single().hash
        assertNotEquals(hash(bill), hash(bill.copy(lines = lines.map { it.copy(categoryId = null) })))
        assertEquals(hash(bill), hash(bill.copy(lines = lines.map { if (it.name == "Rice") it.copy(name = "Basmati") else it })))
    }

    @Test fun `a discount larger than its category's share is taken from the others`() {
        val b = bill.copy(
            lines = listOf(
                BillLine("Rice", Money(10_000)), BillLine("Shirt", Money(70_001), categoryId = 2),
                BillLine("Tomato", Money(29_999), categoryId = 3), BillLine("Discount", Money(-20_000), BillLineKind.CHARGE),
            ),
        )
        assertEquals(90_000L, b.parts().sumOf { it.amount.minor })
        assertEquals(setOf(2L, 3L), b.parts().map { it.categoryId }.toSet())
        val l = Ledger(listOf(b), cats, today)
        assertEquals(l.summary(november).netSpent.minor, l.categorySpend(november).sumOf { it.amount.minor })
        // Items that add up to more than was paid.
        val over = bill.copy(lines = listOf(BillLine("Shirt", Money(100_000), categoryId = 2)))
        assertEquals(listOf(2L to 90_000L), over.parts().map { it.categoryId to it.amount.minor })
    }
}
