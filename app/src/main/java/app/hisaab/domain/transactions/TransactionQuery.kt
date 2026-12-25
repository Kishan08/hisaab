package app.hisaab.domain.transactions

import app.hisaab.core.model.Category
import app.hisaab.core.model.Money
import app.hisaab.core.model.MoneyFormat
import app.hisaab.core.model.Transaction
import app.hisaab.core.model.TxnGroup
import app.hisaab.core.model.TxnStatus
import app.hisaab.core.model.TxnType
import app.hisaab.core.model.parts
import app.hisaab.core.model.sum
import app.hisaab.core.model.within
import java.time.Duration
import java.time.Instant
import java.time.YearMonth

enum class TxnSort { NEWEST, OLDEST, AMOUNT_HIGH, AMOUNT_LOW }

/** Month periods use the attributed month (what totals use); LAST_30_DAYS uses when it happened. */
enum class PeriodFilter { ALL, THIS_MONTH, LAST_MONTH, LAST_30_DAYS }

data class TransactionFilter(
    val query: String = "",
    val types: Set<TxnType> = emptySet(),
    /** Choosing a parent category also matches its subcategories. */
    val categoryIds: Set<Long> = emptySet(),
    val accountIds: Set<Long> = emptySet(),
    val groupIds: Set<Long> = emptySet(),
    val statuses: Set<TxnStatus> = emptySet(),
    val period: PeriodFilter = PeriodFilter.ALL,
    val sort: TxnSort = TxnSort.NEWEST,
) {
    val isActive: Boolean
        get() = query.isNotBlank() || types.isNotEmpty() || categoryIds.isNotEmpty() ||
            accountIds.isNotEmpty() || groupIds.isNotEmpty() || statuses.isNotEmpty() || period != PeriodFilter.ALL
}

/** Pure filtering/sorting so it can be unit-tested; the list is small enough to do in memory. */
object TransactionQuery {

    fun apply(
        transactions: List<Transaction>,
        filter: TransactionFilter,
        categories: List<Category>,
        currentMonth: YearMonth,
        now: Instant,
        groups: List<TxnGroup> = emptyList(),
    ): List<Transaction> {
        val categoryIds = expandCategories(filter.categoryIds, categories)
        val names = categories.associate { it.id to it.name }
        val groupNames = groups.associate { it.id to it.name }
        val needle = filter.query.trim()
        val since30 = now.minus(Duration.ofDays(30))

        val matched = transactions.filter { t ->
            (filter.types.isEmpty() || t.type in filter.types) &&
                (categoryIds.isEmpty() || t.within(categoryIds) != null) &&
                (filter.accountIds.isEmpty() || t.accountId in filter.accountIds || t.toAccountId in filter.accountIds) &&
                (filter.groupIds.isEmpty() || t.groupId in filter.groupIds) &&
                (filter.statuses.isEmpty() || t.status in filter.statuses) &&
                when (filter.period) {
                    PeriodFilter.ALL -> true
                    PeriodFilter.THIS_MONTH -> t.attributedMonth == currentMonth
                    PeriodFilter.LAST_MONTH -> t.attributedMonth == currentMonth.minusMonths(1)
                    PeriodFilter.LAST_30_DAYS -> !t.occurredAt.isBefore(since30) && !t.occurredAt.isAfter(now)
                } &&
                (needle.isEmpty() || matchesText(t, needle, names, groupNames))
        }
        val comparator = when (filter.sort) {
            TxnSort.NEWEST -> compareByDescending<Transaction> { it.occurredAt }.thenByDescending { it.id }
            TxnSort.OLDEST -> compareBy<Transaction> { it.occurredAt }.thenBy { it.id }
            TxnSort.AMOUNT_HIGH -> compareByDescending<Transaction> { it.amount }.thenByDescending { it.occurredAt }
            TxnSort.AMOUNT_LOW -> compareBy<Transaction> { it.amount }.thenByDescending { it.occurredAt }
        }
        return matched.sortedWith(comparator)
    }

    fun expandCategories(ids: Set<Long>, categories: List<Category>): Set<Long> {
        if (ids.isEmpty()) return ids
        return ids + categories.filter { it.parentId in ids }.map { it.id }
    }

    /** Text fields, items, category and group name, case-insensitive; a number also matches the amount ("486" finds ₹486). */
    private fun matchesText(t: Transaction, needle: String, names: Map<Long, String>, groupNames: Map<Long, String>): Boolean {
        val fields = listOfNotNull(
            t.merchant, t.description, t.notes, t.categoryId?.let(names::get), t.groupId?.let(groupNames::get), t.smsSender,
        ) + t.lines.flatMap { listOfNotNull(it.name, it.categoryId?.let(names::get)) }
        if (fields.any { it.contains(needle, ignoreCase = true) }) return true
        val amount = MoneyFormat.parse(needle, t.currency) ?: return false
        return amount == t.amount || MoneyFormat.format(t.amount, t.currency, showSymbol = false)
            .replace(",", "").startsWith(needle.replace(",", ""))
    }
}

/** Confirmed totals for a set of transactions. Unverified and ignored rows never count. */
data class Totals(
    val spent: Money,
    val refunded: Money,
    val income: Money,
    val unverifiedCount: Int,
    /** Put into investment categories after refunds; never part of [spent]. */
    val invested: Money = Money.ZERO,
) {
    /** Spending after refunds. */
    val netSpent: Money get() = spent - refunded
    val saved: Money get() = income - netSpent

    companion object {
        /** Rows in [investmentIds] (see [app.hisaab.core.model.investmentIds]) are saving, not spending, and are left out. */
        fun of(transactions: List<Transaction>, investmentIds: Set<Long> = emptySet()): Totals {
            val (investments, verified) = transactions.filter { it.status == TxnStatus.VERIFIED }.flatMap { it.parts() }
                .partition { it.categoryId in investmentIds && (it.type == TxnType.EXPENSE || it.type == TxnType.REFUND) }
            fun total(type: TxnType) = verified.filter { it.type == type }.map { it.amount }.sum()
            fun invested(type: TxnType) = investments.filter { it.type == type }.map { it.amount }.sum()
            return Totals(
                spent = total(TxnType.EXPENSE),
                refunded = total(TxnType.REFUND),
                income = total(TxnType.INCOME),
                unverifiedCount = transactions.count { it.status == TxnStatus.UNVERIFIED },
                invested = invested(TxnType.EXPENSE) - invested(TxnType.REFUND),
            )
        }
    }
}
