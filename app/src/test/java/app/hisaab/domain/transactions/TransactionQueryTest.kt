package app.hisaab.domain.transactions

import app.hisaab.core.model.Category
import app.hisaab.core.model.CategoryKind
import app.hisaab.core.model.Money
import app.hisaab.core.model.Transaction
import app.hisaab.core.model.TxnStatus
import app.hisaab.core.model.TxnType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId

class TransactionQueryTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val now = Instant.parse("2026-11-07T06:30:00Z")
    private val month = YearMonth.of(2026, 11)

    private val food = Category(1, "Food & dining", CategoryKind.EXPENSE, icon = "restaurant", color = "ORANGE")
    private val cafes = Category(2, "Cafes", CategoryKind.EXPENSE, parentId = 1, icon = "local_cafe", color = "ORANGE")
    private val rent = Category(3, "Rent", CategoryKind.EXPENSE, icon = "home", color = "VIOLET")
    private val salary = Category(4, "Salary", CategoryKind.INCOME, icon = "work", color = "GREEN")
    private val categories = listOf(food, cafes, rent, salary)

    private fun txn(
        id: Long,
        amount: Long,
        daysAgo: Long = 0,
        type: TxnType = TxnType.EXPENSE,
        category: Long? = 1,
        account: Long? = null,
        toAccount: Long? = null,
        merchant: String? = null,
        notes: String? = null,
        status: TxnStatus = TxnStatus.VERIFIED,
        attributed: YearMonth? = null,
    ): Transaction {
        val at = now.minus(Duration.ofDays(daysAgo))
        val base = Transaction(
            id = id, type = type, amount = Money(amount), categoryId = category, accountId = account, toAccountId = toAccount,
            merchant = merchant, notes = notes, occurredAt = at, zoneId = zone, status = status,
        )
        return if (attributed != null) base.copy(attributedMonth = attributed) else base
    }

    private val all = listOf(
        txn(1, 48_600, merchant = "Swiggy"),
        txn(2, 2_500_000, daysAgo = 5, category = 3, account = 10, notes = "November rent"),
        txn(3, 18_000, daysAgo = 2, category = 2, merchant = "Third Wave Coffee", status = TxnStatus.UNVERIFIED),
        txn(4, 9_000_000, daysAgo = 6, type = TxnType.INCOME, category = 4, account = 10),
        txn(5, 1_000_000, daysAgo = 3, type = TxnType.TRANSFER, category = null, account = 10, toAccount = 11),
        // Salary that arrived on 31 Oct but counts for November.
        txn(6, 8_000_000, daysAgo = 7, type = TxnType.INCOME, category = 4, attributed = month),
        txn(7, 30_000, daysAgo = 35, merchant = "Swiggy"),
    )

    private fun run(filter: TransactionFilter) = TransactionQuery.apply(all, filter, categories, month, now).map { it.id }

    @Test fun `default is everything newest first`() {
        assertEquals(listOf(1L, 3, 5, 2, 4, 6, 7), run(TransactionFilter()))
    }

    @Test fun `type and status filters`() {
        assertEquals(listOf(4L, 6), run(TransactionFilter(types = setOf(TxnType.INCOME))))
        assertEquals(listOf(3L), run(TransactionFilter(statuses = setOf(TxnStatus.UNVERIFIED))))
    }

    @Test fun `parent category includes its subcategories`() {
        assertEquals(listOf(1L, 3, 7), run(TransactionFilter(categoryIds = setOf(1))))
        assertEquals(listOf(3L), run(TransactionFilter(categoryIds = setOf(2))))
    }

    @Test fun `account filter matches either side of a transfer`() {
        assertEquals(listOf(5L, 2, 4), run(TransactionFilter(accountIds = setOf(10))))
        assertEquals(listOf(5L), run(TransactionFilter(accountIds = setOf(11))))
    }

    @Test fun `month periods use the attributed month`() {
        // #6 happened in October but is counted in November.
        assertEquals(listOf(1L, 3, 5, 2, 4, 6), run(TransactionFilter(period = PeriodFilter.THIS_MONTH)))
        assertEquals(listOf(7L), run(TransactionFilter(period = PeriodFilter.LAST_MONTH)))
        assertEquals(listOf(1L, 3, 5, 2, 4, 6), run(TransactionFilter(period = PeriodFilter.LAST_30_DAYS)))
    }

    @Test fun `search covers merchant, notes, category and amount`() {
        assertEquals(listOf(1L, 7), run(TransactionFilter(query = "swig")))
        assertEquals(listOf(2L), run(TransactionFilter(query = "NOVEMBER")))
        assertEquals(listOf(3L), run(TransactionFilter(query = "cafes")))
        assertEquals(listOf(1L), run(TransactionFilter(query = "486")))
        assertEquals(listOf(2L), run(TransactionFilter(query = "25,000")))
        assertTrue(run(TransactionFilter(query = "zzz")).isEmpty())
    }

    @Test fun `sorting by amount`() {
        assertEquals(listOf(4L, 6, 2, 5, 1, 7, 3), run(TransactionFilter(sort = TxnSort.AMOUNT_HIGH)))
        assertEquals(listOf(3L, 7, 1), run(TransactionFilter(sort = TxnSort.AMOUNT_LOW)).take(3))
        assertEquals(7L, run(TransactionFilter(sort = TxnSort.OLDEST)).first())
    }

    @Test fun `filters combine`() {
        assertEquals(listOf(1L), run(TransactionFilter(query = "swiggy", period = PeriodFilter.THIS_MONTH)))
        assertTrue(TransactionFilter(query = " x").isActive)
        assertFalse(TransactionFilter(sort = TxnSort.OLDEST).isActive)
    }

    @Test fun `totals count confirmed rows only and net out refunds`() {
        val totals = Totals.of(
            all + txn(8, 10_000, type = TxnType.REFUND, merchant = "Swiggy") +
                txn(9, 99_999, status = TxnStatus.IGNORED),
        )
        // Expenses 1, 2, 7 are verified; 3 is unconfirmed; 9 is ignored.
        assertEquals(Money(48_600 + 2_500_000 + 30_000), totals.spent)
        assertEquals(Money(10_000), totals.refunded)
        assertEquals(Money(48_600 + 2_500_000 + 30_000 - 10_000), totals.netSpent)
        assertEquals(Money(17_000_000), totals.income)
        assertEquals(1, totals.unverifiedCount)
        assertEquals(totals.income - totals.netSpent, totals.saved)
    }
}
