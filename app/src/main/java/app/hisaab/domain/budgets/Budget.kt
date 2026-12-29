package app.hisaab.domain.budgets

import app.hisaab.core.model.Money
import app.hisaab.core.model.MoneyFormat
import app.hisaab.domain.analytics.Ledger

/** A monthly limit for all spending ([categoryId] null) or for one top-level category with its subcategories. */
data class Budget(val id: Long, val categoryId: Long?, val limit: Money)

/** How much of a limit is used. [pct] is where the level starts, and what's stored once it was announced. */
enum class BudgetLevel(val pct: Int) { ON_TRACK(0), ALMOST(80), REACHED(100) }

/** A budget against this month's spending. */
data class BudgetStatus(
    val budget: Budget,
    /** After refunds, never below zero: a refund for last month's purchase doesn't raise this month's limit. */
    val spent: Money,
    /** Days left in the month, including today. */
    val daysLeft: Int,
) {
    /** Negative when over the limit. */
    val left: Money get() = budget.limit - spent

    /** Rounded down, so 100% always means the limit was reached. */
    val pct: Int get() = (spent.minor * 100 / budget.limit.minor).coerceAtMost(MAX_PCT).toInt()

    val level: BudgetLevel get() = BudgetLevel.entries.last { pct >= it.pct }

    /** What's left spread over the remaining days, in whole rupees; null when that's nothing. */
    val perDay: Money? get() = Money(left.minor / daysLeft / 100 * 100).takeIf { it.isPositive }

    /** The state in words, so colour is never the only sign. */
    val label: String
        get() = when {
            left.isNegative -> "Over by ${MoneyFormat.format(-left)}"
            left.isZero -> "Limit reached"
            level == BudgetLevel.ALMOST -> "Almost used"
            else -> "On track"
        }

    private companion object {
        const val MAX_PCT = 9_999L
    }
}

object BudgetCalculator {
    /** This month's budgets: the overall one first, then the most used. */
    fun statuses(ledger: Ledger, budgets: List<Budget>): List<BudgetStatus> {
        val month = ledger.currentMonth
        val daysLeft = month.lengthOfMonth() - ledger.today.dayOfMonth + 1
        return budgets.map { b ->
            val spent = if (b.categoryId == null) ledger.summary(month).netSpent else ledger.categoryStats(b.categoryId, month).amount
            BudgetStatus(b, Money(maxOf(spent.minor, 0L)), daysLeft)
        }.sortedWith(compareBy<BudgetStatus> { it.budget.categoryId != null }.thenByDescending { it.pct })
    }
}
