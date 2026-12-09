package app.hisaab.domain.groups

import app.hisaab.core.model.Category
import app.hisaab.core.model.Money
import app.hisaab.core.model.PaymentMethod
import app.hisaab.core.model.Transaction
import app.hisaab.core.model.TxnStatus
import app.hisaab.core.model.TxnType
import app.hisaab.core.model.investmentIds
import app.hisaab.core.model.sum
import app.hisaab.domain.analytics.CategorySpend
import app.hisaab.domain.analytics.Ledger
import app.hisaab.domain.analytics.MethodSpend
import app.hisaab.domain.analytics.MonthRange
import app.hisaab.domain.transactions.Totals
import java.time.LocalDate
import java.time.YearMonth

/**
 * Figures for one group's detail page. Uses the same rules as the rest of the app: only confirmed rows count,
 * spending is expenses minus refunds, transfers are never spending.
 */
data class GroupSummary(
    /** Members shown, ignored ones excluded. */
    val itemCount: Int,
    val spent: Money,
    val refunded: Money,
    val expenseCount: Int,
    /** Confirmed transfers in the group, e.g. the card-bill payment. */
    val paid: Money,
    val unconfirmedCount: Int,
    val firstDate: LocalDate?,
    val lastDate: LocalDate?,
    /** Top-level categories, largest first. */
    val categories: List<CategorySpend>,
    val methods: List<MethodSpend>,
    /**
     * Bank-transfer expenses that look like the card bill itself: the group has card spends but no transfer paying
     * them, and this one is within [BILL_TOLERANCE_PCT]% of the card total. Counted as spending, they double the card
     * spends; they should be transfers. UPI or cash spends next to card spends (one shop, two ways to pay) are normal.
     */
    val likelyBillPayments: List<Transaction>,
) {
    val netSpent: Money get() = spent - refunded

    /** Paid minus spent; positive when more was paid than spent. Only meaningful when [paid] is positive. */
    val paidMinusSpent: Money get() = paid - netSpent

    companion object {
        /** How close a bank debit must be to the card total to look like the bill (bills often add a fee or interest). */
        const val BILL_TOLERANCE_PCT = 10

        /** [month] limits it to transactions counted in that month; null is the whole group. */
        fun of(members: List<Transaction>, categories: List<Category>, today: LocalDate, month: YearMonth? = null): GroupSummary {
            val shown = members.filter { it.status != TxnStatus.IGNORED && (month == null || it.attributedMonth == month) }
            val verified = shown.filter { it.status == TxnStatus.VERIFIED }
            val investmentIds = categories.investmentIds()
            val totals = Totals.of(shown, investmentIds)
            val paid = verified.filter { it.type == TxnType.TRANSFER }.map { it.amount }.sum()

            val ledger = Ledger(shown, categories, today)
            val months = verified.map { it.attributedMonth }
            val range = if (months.isEmpty()) null else MonthRange(months.min(), months.max())

            // Investments (a SIP by bank transfer) are never the card bill.
            val expenses = verified.filter { it.type == TxnType.EXPENSE && it.categoryId !in investmentIds }
            val cardSpend = expenses.filter { it.paymentMethod == PaymentMethod.CREDIT_CARD }.sumOf { it.amount.minor }
            val billLike = if (cardSpend == 0L || paid.isPositive) emptyList() else expenses.filter {
                it.paymentMethod == PaymentMethod.BANK_TRANSFER &&
                    Math.abs(it.amount.minor - cardSpend) * 100 <= cardSpend * BILL_TOLERANCE_PCT
            }

            val dates = shown.map { it.occurredAt.atZone(it.zoneId).toLocalDate() }
            return GroupSummary(
                itemCount = shown.size,
                spent = totals.spent,
                refunded = totals.refunded,
                expenseCount = expenses.size,
                paid = paid,
                unconfirmedCount = totals.unverifiedCount,
                firstDate = dates.minOrNull(),
                lastDate = dates.maxOrNull(),
                categories = range?.let(ledger::categorySpend).orEmpty(),
                methods = range?.let(ledger::paymentMethods).orEmpty(),
                likelyBillPayments = billLike,
            )
        }
    }
}
