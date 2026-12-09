package app.hisaab.domain.recurring

import app.hisaab.core.model.RecurringRule
import app.hisaab.core.model.Transaction
import app.hisaab.core.model.TxnSource
import app.hisaab.core.model.TxnStatus
import app.hisaab.core.model.TxnType
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime

/** When recurring rules fall due and what they log. Pure, so every edge (31st, February, catch-up) is unit-tested. */
object RecurringSchedule {
    /** Entries are logged at this local time on the due day. */
    val POST_TIME: LocalTime = LocalTime.of(9, 0)

    /** A bank SMS this close in time to a logged entry, same type, is probably the same payment... */
    val DUPLICATE_WINDOW: Duration = Duration.ofDays(3)

    /** ...and its amount within this percentage either way (salary and bills vary a little). */
    const val DUPLICATE_AMOUNT_PCT = 10L

    /** Pay days from here on usually pay for the next month, so "count in next month" is suggested. */
    const val NEXT_MONTH_SUGGESTED_FROM_DAY = 25

    fun dueDate(month: YearMonth, dayOfMonth: Int): LocalDate = month.atDay(minOf(dayOfMonth, month.lengthOfMonth()))

    fun dueAt(rule: RecurringRule, month: YearMonth, zone: ZoneId): ZonedDateTime =
        dueDate(month, rule.dayOfMonth).atTime(POST_TIME).atZone(zone)

    /** First month not logged yet, or null when the rule has ended. */
    fun firstUnlogged(rule: RecurringRule): YearMonth? {
        val next = rule.postedThrough?.plusMonths(1)?.let { maxOf(it, rule.startMonth) } ?: rule.startMonth
        return next.takeIf { rule.endMonth == null || !it.isAfter(rule.endMonth) }
    }

    /** Months due by [now] and not logged yet, oldest first. A paused rule has none. */
    fun dueMonths(rule: RecurringRule, now: ZonedDateTime): List<YearMonth> {
        if (rule.isPaused) return emptyList()
        var month = firstUnlogged(rule) ?: return emptyList()
        return buildList {
            while ((rule.endMonth == null || !month.isAfter(rule.endMonth)) && !dueAt(rule, month, now.zone).isAfter(now)) {
                add(month)
                month = month.plusMonths(1)
            }
        }
    }

    /** When the next entry falls due (possibly already past), or null when paused or ended. */
    fun nextDue(rule: RecurringRule, zone: ZoneId): ZonedDateTime? =
        if (rule.isPaused) null else firstUnlogged(rule)?.let { dueAt(rule, it, zone) }

    /**
     * The months due while a rule was paused are skipped, not caught up: resuming marks everything due by [now] as
     * done. Returns the new posted-through month.
     */
    fun postedThroughOnResume(rule: RecurringRule, now: ZonedDateTime): YearMonth? {
        val thisMonth = YearMonth.from(now)
        val lastDue = if (dueAt(rule, thisMonth, now.zone).isAfter(now)) thisMonth.minusMonths(1) else thisMonth
        val capped = rule.endMonth?.let { minOf(it, lastDue) } ?: lastDue
        if (capped.isBefore(rule.startMonth)) return rule.postedThrough
        return rule.postedThrough?.let { maxOf(it, capped) } ?: capped
    }

    /** The month an entry for [month] is reported in. */
    fun attributedMonth(rule: RecurringRule, month: YearMonth): YearMonth =
        if (rule.type == TxnType.INCOME && rule.countInNextMonth) month.plusMonths(1) else month

    /** The transaction logged for [month]. */
    fun entryFor(rule: RecurringRule, month: YearMonth, zone: ZoneId, now: Instant): Transaction {
        val amount = requireNotNull(rule.amountFor(month)) { "rule has no amount" }
        return Transaction(
            type = rule.type,
            amount = amount,
            currency = rule.currency,
            categoryId = rule.categoryId,
            accountId = rule.accountId,
            paymentMethod = rule.paymentMethod,
            merchant = rule.merchant ?: rule.name,
            description = rule.name,
            notes = rule.notes,
            occurredAt = dueAt(rule, month, zone).toInstant(),
            zoneId = zone,
            attributedMonth = attributedMonth(rule, month),
            source = TxnSource.RECURRING,
            status = TxnStatus.VERIFIED,
            createdAt = now,
            updatedAt = now,
            groupId = rule.groupId,
            recurringRuleId = rule.id,
            recurringMonth = month,
        )
    }
}
