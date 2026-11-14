package app.hisaab.domain.groups

import app.hisaab.core.model.Category
import app.hisaab.core.model.CategoryKind
import app.hisaab.core.model.Money
import app.hisaab.core.model.PaymentMethod
import app.hisaab.core.model.Transaction
import app.hisaab.core.model.TxnGroup
import app.hisaab.core.model.TxnStatus
import app.hisaab.core.model.TxnType
import app.hisaab.domain.analytics.Ledger
import app.hisaab.domain.analytics.MonthRange
import app.hisaab.domain.transactions.ListEntries
import app.hisaab.domain.transactions.ListEntry
import app.hisaab.domain.transactions.TransactionFilter
import app.hisaab.domain.transactions.TransactionQuery
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** Groups in the list, filter, ledger and the group detail summary. */
class GroupsDomainTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val now = Instant.parse("2026-11-14T06:30:00Z")
    private val today = LocalDate.of(2026, 11, 14)
    private val nov = YearMonth.of(2026, 11)

    private val groceries = Category(1, "Groceries", CategoryKind.EXPENSE, icon = "local_grocery_store", color = "GREEN")
    private val household = Category(2, "Household", CategoryKind.EXPENSE, icon = "home", color = "BLUE")
    private val categories = listOf(groceries, household)
    private val dmart = TxnGroup(id = 10, name = "DMart", icon = "local_mall", color = "BLUE")

    private fun txn(
        id: Long,
        amount: Long,
        hoursAgo: Long = 0,
        type: TxnType = TxnType.EXPENSE,
        category: Long? = 1,
        group: Long? = null,
        method: PaymentMethod = PaymentMethod.UPI,
        status: TxnStatus = TxnStatus.VERIFIED,
    ) = Transaction(
        id = id, type = type, amount = Money(amount), categoryId = if (type == TxnType.TRANSFER) null else category,
        occurredAt = now.minus(Duration.ofHours(hoursAgo)), zoneId = zone, groupId = group, paymentMethod = method, status = status,
        accountId = if (type == TxnType.TRANSFER) 1 else null, toAccountId = if (type == TxnType.TRANSFER) 2 else null,
    )

    @Test fun `grouped transactions collapse into one entry at the first member's place`() {
        val sorted = listOf(
            txn(1, 100, hoursAgo = 0),
            txn(2, 200, hoursAgo = 1, group = 10),
            txn(3, 300, hoursAgo = 2),
            txn(4, 400, hoursAgo = 3, group = 10),
            txn(5, 500, hoursAgo = 4, group = 99), // unknown group: stays a single row
        )
        val entries = ListEntries.build(sorted, knownGroups = setOf(10))
        assertEquals(4, entries.size)
        assertEquals(1L, (entries[0] as ListEntry.Single).transaction.id)
        val g = entries[1] as ListEntry.Group
        assertEquals(10L, g.groupId)
        assertEquals(listOf(2L, 4L), g.items.map { it.id })
        assertEquals(2L, g.anchor.id)
        assertEquals(listOf(3L, 5L), entries.drop(2).map { (it as ListEntry.Single).transaction.id })
    }

    @Test fun `filter and search by group`() {
        val all = listOf(txn(1, 100, group = 10), txn(2, 200), txn(3, 300, group = 11))
        val byGroup = TransactionQuery.apply(all, TransactionFilter(groupIds = setOf(10)), categories, nov, now)
        assertEquals(listOf(1L), byGroup.map { it.id })
        val byName = TransactionQuery.apply(all, TransactionFilter(query = "dma"), categories, nov, now, listOf(dmart))
        assertEquals(listOf(1L), byName.map { it.id })
        assertTrue(TransactionFilter(groupIds = setOf(10)).isActive)
    }

    @Test fun `ledger splits spending by group and the rows add up to the total`() {
        val rows = listOf(
            txn(1, 5_000_00, group = 10),
            txn(2, 3_000_00, group = 10, category = 2),
            txn(3, 500_00, group = 10, type = TxnType.REFUND),
            txn(4, 2_000_00),
            txn(5, 9_999_00, group = 10, status = TxnStatus.UNVERIFIED), // not counted
            txn(6, 10_000_00, group = 10, type = TxnType.TRANSFER), // never spending
        )
        val ledger = Ledger(rows, categories, today)
        val groups = ledger.groups(MonthRange.single(nov))
        assertEquals(listOf(10L, null), groups.map { it.groupId })
        assertEquals(7_500_00L, groups[0].amount.minor)
        assertEquals(2, groups[0].count)
        assertEquals(2_000_00L, groups[1].amount.minor)
        assertEquals(ledger.summary(nov).netSpent.minor, groups.sumOf { it.amount.minor })
        assertEquals(79, groups[0].pct)
    }

    @Test fun `group summary splits by category and method, and compares paid with spent`() {
        val members = listOf(
            txn(1, 6_000_00, group = 10, method = PaymentMethod.CREDIT_CARD),
            txn(2, 3_850_00, group = 10, category = 2, method = PaymentMethod.CREDIT_CARD),
            txn(3, 10_000_00, group = 10, type = TxnType.TRANSFER, method = PaymentMethod.BANK_TRANSFER),
            txn(4, 99_00, group = 10, status = TxnStatus.UNVERIFIED),
            txn(5, 1_00, group = 10, status = TxnStatus.IGNORED),
        )
        val s = GroupSummary.of(members, categories, today)
        assertEquals(4, s.itemCount) // ignored left out
        assertEquals(9_850_00L, s.netSpent.minor)
        assertEquals(2, s.expenseCount)
        assertEquals(10_000_00L, s.paid.minor)
        assertEquals(150_00L, s.paidMinusSpent.minor)
        assertEquals(1, s.unconfirmedCount)
        assertEquals(listOf(1L, 2L), s.categories.map { it.categoryId })
        assertEquals(listOf(PaymentMethod.CREDIT_CARD), s.methods.map { it.method })
        assertTrue(s.likelyBillPayments.isEmpty())
    }

    @Test fun `a bank debit saved as an expense next to card spends is flagged as a likely bill payment`() {
        val members = listOf(
            txn(1, 6_000_00, group = 10, method = PaymentMethod.CREDIT_CARD),
            txn(2, 4_000_00, group = 10, method = PaymentMethod.CREDIT_CARD),
            txn(3, 10_000_00, group = 10, method = PaymentMethod.BANK_TRANSFER), // should have been a transfer
            txn(4, 300_00, group = 10, method = PaymentMethod.UPI), // small, unrelated
        )
        val s = GroupSummary.of(members, categories, today)
        assertEquals(listOf(3L), s.likelyBillPayments.map { it.id })
    }

    @Test fun `month scope limits the summary to that counted month`() {
        val oct = txn(1, 1_000_00, group = 10).copy(attributedMonth = YearMonth.of(2026, 10))
        val members = listOf(oct, txn(2, 2_000_00, group = 10))
        assertEquals(3_000_00L, GroupSummary.of(members, categories, today).netSpent.minor)
        assertEquals(2_000_00L, GroupSummary.of(members, categories, today, nov).netSpent.minor)
        assertEquals(1, GroupSummary.of(members, categories, today, nov).itemCount)
    }

    @Test fun `paying one shop by card and UPI is not a bill payment`() {
        val members = listOf(
            txn(1, 2_000_00, group = 10, method = PaymentMethod.CREDIT_CARD),
            txn(2, 3_000_00, group = 10, method = PaymentMethod.UPI),
            txn(3, 2_500_00, group = 10, method = PaymentMethod.BANK_TRANSFER), // not close to the card total
        )
        assertTrue(GroupSummary.of(members, categories, today).likelyBillPayments.isEmpty())
    }

    @Test fun `no bill warning once the payment is recorded as a transfer`() {
        val members = listOf(
            txn(1, 10_000_00, group = 10, method = PaymentMethod.CREDIT_CARD),
            txn(2, 10_000_00, group = 10, type = TxnType.TRANSFER),
            txn(3, 10_200_00, group = 10, method = PaymentMethod.BANK_TRANSFER),
        )
        assertTrue(GroupSummary.of(members, categories, today).likelyBillPayments.isEmpty())
    }

    @Test fun `a group whose refunds outweigh its spending keeps a negative row, so rows still add up`() {
        val rows = listOf(
            txn(1, 1_000_00, group = 10, type = TxnType.REFUND),
            txn(2, 3_000_00),
        )
        val ledger = Ledger(rows, categories, today)
        val groups = ledger.groups(MonthRange.single(nov))
        assertEquals(listOf(null, 10L), groups.map { it.groupId })
        assertEquals(-1_000_00L, groups[1].amount.minor)
        assertEquals(0, groups[1].pct)
        assertEquals(ledger.summary(nov).netSpent.minor, groups.sumOf { it.amount.minor })
    }

    @Test fun `a group spanning months gets one entry per month bucket`() {
        val sorted = listOf(
            txn(1, 100, group = 10),
            txn(2, 200, hoursAgo = 24 * 20, group = 10), // 25 Oct
        )
        val byMonth = ListEntries.build(sorted, setOf(10)) { YearMonth.from(it.occurredAt.atZone(it.zoneId)) }
        assertEquals(2, byMonth.size)
        assertEquals(2, byMonth.map { (it as ListEntry.Group).key }.toSet().size)
        assertEquals(1, ListEntries.build(sorted, setOf(10)).size)
    }
}
