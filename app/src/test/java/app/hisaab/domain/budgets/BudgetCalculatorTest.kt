package app.hisaab.domain.budgets

import app.hisaab.core.model.Category
import app.hisaab.core.model.CategoryKind
import app.hisaab.core.model.Money
import app.hisaab.core.model.Transaction
import app.hisaab.core.model.TxnStatus
import app.hisaab.core.model.TxnType
import app.hisaab.domain.analytics.Ledger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class BudgetCalculatorTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val categories = listOf(
        Category(id = 1, name = "Food", kind = CategoryKind.EXPENSE, icon = "x", color = "BLUE"),
        Category(id = 2, name = "Snacks", kind = CategoryKind.EXPENSE, parentId = 1, icon = "x", color = "BLUE"),
        Category(id = 3, name = "SIP", kind = CategoryKind.EXPENSE, icon = "x", color = "BLUE", isInvestment = true),
    )

    private fun txn(rupees: Long, category: Long, type: TxnType = TxnType.EXPENSE, status: TxnStatus = TxnStatus.VERIFIED, day: LocalDate = LocalDate.of(2026, 12, 1)) =
        Transaction(type = type, amount = Money(rupees * 100), categoryId = category, occurredAt = day.atTime(12, 0).atZone(zone).toInstant(), zoneId = zone, status = status)

    private fun statuses(today: LocalDate, budgets: List<Budget>, vararg t: Transaction) = BudgetCalculator.statuses(Ledger(t.toList(), categories, today), budgets)

    private val overall = Budget(1, null, Money(10_000_00))
    private val food = Budget(2, 1, Money(1_000_00))

    @Test fun `counts subcategories and refunds, but not investments, unconfirmed or other months`() {
        val (all, cat) = statuses(
            LocalDate.of(2026, 12, 22), listOf(food, overall),
            txn(500, 1), txn(400, 2), txn(100, 1, TxnType.REFUND), txn(5_000, 3),
            txn(700, 1, status = TxnStatus.UNVERIFIED), txn(900, 1, day = LocalDate.of(2026, 11, 30)),
        )
        assertEquals("the overall budget comes first", overall, all.budget)
        assertEquals(Money(800_00), all.spent)
        assertEquals(Money(800_00), cat.spent)
        assertEquals(BudgetLevel.ALMOST, cat.level)
        assertEquals("Almost used", cat.label)
        // 10 days left counting today: 9,200 / 10.
        assertEquals(10, all.daysLeft)
        assertEquals(Money(920_00), all.perDay)
    }

    @Test fun `levels start exactly at 80 and 100 percent`() {
        fun at(paise: Long) = BudgetStatus(food, Money(paise), 5)
        assertEquals(BudgetLevel.ON_TRACK, at(799_99).level)
        assertEquals(BudgetLevel.ALMOST, at(800_00).level)
        assertEquals("99.99% isn't shown as 100", 99, at(999_99).pct)
        assertEquals(BudgetLevel.ALMOST, at(999_99).level)
        assertEquals("Limit reached", at(1_000_00).label)
        assertEquals(BudgetLevel.REACHED, at(1_350_00).level)
        assertEquals("Over by ₹350", at(1_350_00).label)
        assertNull(at(1_350_00).perDay)
    }

    @Test fun `the last day has one day left and whole rupees per day`() {
        val s = statuses(LocalDate.of(2026, 12, 31), listOf(food), txn(1, 1)).single()
        assertEquals(1, s.daysLeft)
        assertEquals(Money(999_00), s.perDay)
        assertEquals(Money(333_00), s.copy(daysLeft = 3).perDay)
        assertNull("less than a rupee a day isn't a useful hint", BudgetStatus(food, Money(999_50), 5).perDay)
    }

    @Test fun `refunds larger than spending don't raise the limit`() {
        val s = statuses(LocalDate.of(2026, 12, 5), listOf(food), txn(300, 1, TxnType.REFUND)).single()
        assertEquals(Money.ZERO, s.spent)
        assertEquals(Money(1_000_00), s.left)
    }
}
