package app.hisaab.domain.analytics

import app.hisaab.core.model.Category
import app.hisaab.core.model.CategoryKind
import app.hisaab.core.model.Money
import app.hisaab.core.model.Transaction
import app.hisaab.core.model.TxnType
import app.hisaab.core.model.investmentIds
import app.hisaab.domain.transactions.Totals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** Money put into investment categories is saving, not spending. */
class InvestmentSpendingTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val today = LocalDate.of(2026, 11, 20)
    private val nov = YearMonth.of(2026, 11)

    private val food = Category(1, "Food", CategoryKind.EXPENSE, icon = "restaurant", color = "ORANGE")
    private val investments = Category(2, "Investments", CategoryKind.EXPENSE, icon = "show_chart", color = "GREEN", isInvestment = true)
    private val sip = Category(3, "SIP", CategoryKind.EXPENSE, parentId = 2, icon = "trending_up", color = "GREEN")
    private val salary = Category(10, "Salary", CategoryKind.INCOME, icon = "work", color = "GREEN")
    private val categories = listOf(food, investments, sip, salary)

    private fun txn(rupees: Long, category: Long, type: TxnType = TxnType.EXPENSE, day: Int = 5) = Transaction(
        type = type,
        amount = Money(rupees * 100),
        categoryId = category,
        occurredAt = nov.atDay(day).atStartOfDay(zone).plusHours(12).toInstant(),
        zoneId = zone,
    )

    private val rows = listOf(
        txn(50_000, 10, TxnType.INCOME, day = 1),
        txn(2_000, 1),
        txn(5_000, 3), // SIP, a subcategory of Investments
        txn(1_000, 2),
    )

    @Test fun `subcategories follow their parent`() {
        assertEquals(setOf(2L, 3L), categories.investmentIds())
    }

    @Test fun `investments are left out of spending and shown as invested`() {
        val l = Ledger(rows, categories, today)
        val s = l.summary(nov)
        assertEquals(Money(2_000_00), s.netSpent)
        assertEquals(Money(6_000_00), s.invested)
        assertEquals(Money(48_000_00), s.saved)
        assertEquals(1, s.expenseCount)
        assertEquals(listOf<Long?>(1), l.categorySpend(MonthRange.single(nov)).map { it.categoryId })
        assertEquals(Money(2_000_00), l.daily(nov).reduce { a, b -> a + b })
        // The Investments page still has its figures.
        assertEquals(Money(6_000_00), l.categoryStats(2, nov).amount)
    }

    @Test fun `list totals leave investments out too`() {
        assertEquals(Money(2_000_00), Totals.of(rows, categories.investmentIds()).netSpent)
        assertEquals(Money(6_000_00), Totals.of(rows, categories.investmentIds()).invested)
        assertEquals(Money(8_000_00), Totals.of(rows).netSpent)
    }
}
