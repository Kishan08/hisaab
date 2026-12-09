package app.hisaab.core.model

import java.time.YearMonth

/**
 * An expense or income that repeats every month on the same day (an EMI, a SIP, rent, salary). Each due month is
 * logged once as a normal transaction; changing the rule never touches months already logged.
 */
data class RecurringRule(
    val id: Long = 0,
    val name: String,
    /** EXPENSE or INCOME. */
    val type: TxnType,
    val categoryId: Long,
    val accountId: Long? = null,
    val paymentMethod: PaymentMethod = PaymentMethod.OTHER,
    val merchant: String? = null,
    val notes: String? = null,
    val groupId: Long? = null,
    /** 1–31. In a shorter month it falls on the last day, so 31 means "last day of the month". */
    val dayOfMonth: Int,
    /** Income only: report it in the month after it arrives (salary paid on the 31st is next month's money). */
    val countInNextMonth: Boolean = false,
    val startMonth: YearMonth,
    /** Last month to log, or null to repeat until stopped. */
    val endMonth: YearMonth? = null,
    /** Last month already logged (or skipped); null before the first. */
    val postedThrough: YearMonth? = null,
    val isPaused: Boolean = false,
    /** Amount changes, oldest first; the first one starts at [startMonth]. */
    val amounts: List<RecurringAmount> = emptyList(),
    val currency: String = MoneyFormat.DEFAULT_CURRENCY,
) {
    init {
        require(type == TxnType.EXPENSE || type == TxnType.INCOME) { "A recurring rule is an expense or an income" }
        require(dayOfMonth in 1..31) { "day of month must be 1–31" }
        require(endMonth == null || !endMonth.isBefore(startMonth)) { "ends before it starts" }
    }

    /** The amount in effect for [month]: the latest change starting on or before it (the first, before it starts). */
    fun amountFor(month: YearMonth): Money? = amounts.lastOrNull { !it.fromMonth.isAfter(month) }?.amount
        ?: amounts.firstOrNull()?.amount
}

data class RecurringAmount(val fromMonth: YearMonth, val amount: Money)
