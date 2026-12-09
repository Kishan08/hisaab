package app.hisaab.domain.recurring

import app.hisaab.core.model.Money
import app.hisaab.core.model.RecurringAmount
import app.hisaab.core.model.RecurringRule
import app.hisaab.core.model.TxnSource
import app.hisaab.core.model.TxnType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime

class RecurringScheduleTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val jan = YearMonth.of(2026, 1)

    private fun rule(
        day: Int = 5,
        start: YearMonth = jan,
        end: YearMonth? = null,
        postedThrough: YearMonth? = null,
        paused: Boolean = false,
        type: TxnType = TxnType.EXPENSE,
        nextMonth: Boolean = false,
        amounts: List<RecurringAmount> = listOf(RecurringAmount(start, Money(25_000_00))),
    ) = RecurringRule(
        id = 7, name = "Home loan EMI", type = type, categoryId = 14, dayOfMonth = day, countInNextMonth = nextMonth,
        startMonth = start, endMonth = end, postedThrough = postedThrough, isPaused = paused, amounts = amounts,
    )

    private fun at(y: Int, m: Int, d: Int, h: Int = 12) = ZonedDateTime.of(y, m, d, h, 0, 0, 0, zone)

    @Test fun `day 31 and 30 fall on the last day of shorter months, leap years included`() {
        assertEquals(LocalDate.of(2026, 2, 28), RecurringSchedule.dueDate(YearMonth.of(2026, 2), 31))
        assertEquals(LocalDate.of(2028, 2, 29), RecurringSchedule.dueDate(YearMonth.of(2028, 2), 30))
        assertEquals(LocalDate.of(2026, 4, 30), RecurringSchedule.dueDate(YearMonth.of(2026, 4), 31))
        assertEquals(LocalDate.of(2026, 3, 31), RecurringSchedule.dueDate(YearMonth.of(2026, 3), 31))
    }

    @Test fun `a month is due from 9 am on its day`() {
        assertEquals(emptyList<YearMonth>(), RecurringSchedule.dueMonths(rule(), at(2026, 1, 5, 8)))
        assertEquals(listOf(jan), RecurringSchedule.dueMonths(rule(), at(2026, 1, 5, 9)))
    }

    @Test fun `missed months are caught up oldest first, and logged months are not repeated`() {
        val now = at(2026, 4, 10)
        assertEquals(listOf(jan, jan.plusMonths(1), jan.plusMonths(2), jan.plusMonths(3)), RecurringSchedule.dueMonths(rule(), now))
        assertEquals(listOf(jan.plusMonths(3)), RecurringSchedule.dueMonths(rule(postedThrough = jan.plusMonths(2)), now))
        assertEquals(emptyList<YearMonth>(), RecurringSchedule.dueMonths(rule(postedThrough = jan.plusMonths(3)), now))
    }

    @Test fun `an ended or paused rule logs nothing more`() {
        val now = at(2026, 6, 10)
        assertEquals(listOf(jan, jan.plusMonths(1)), RecurringSchedule.dueMonths(rule(end = jan.plusMonths(1)), now))
        assertNull(RecurringSchedule.nextDue(rule(end = jan.plusMonths(1), postedThrough = jan.plusMonths(1)), zone))
        assertEquals(emptyList<YearMonth>(), RecurringSchedule.dueMonths(rule(paused = true), now))
        assertNull(RecurringSchedule.nextDue(rule(paused = true), zone))
    }

    @Test fun `next due is the first month not logged`() {
        assertEquals(at(2026, 3, 5, 9), RecurringSchedule.nextDue(rule(postedThrough = jan.plusMonths(1)), zone))
        assertEquals(at(2026, 1, 5, 9), RecurringSchedule.nextDue(rule(), zone))
    }

    @Test fun `resuming skips the months due while paused`() {
        val paused = rule(postedThrough = jan, paused = true)
        // 10 Apr: April's 5th has passed, so January to April count as done.
        assertEquals(jan.plusMonths(3), RecurringSchedule.postedThroughOnResume(paused, at(2026, 4, 10)))
        // 3 Apr: April isn't due yet, so it will still be logged.
        assertEquals(jan.plusMonths(2), RecurringSchedule.postedThroughOnResume(paused, at(2026, 4, 3)))
        // Never earlier than what was already logged, never past the end.
        assertEquals(jan, RecurringSchedule.postedThroughOnResume(paused, at(2026, 1, 2)))
        assertEquals(jan.plusMonths(1), RecurringSchedule.postedThroughOnResume(paused.copy(endMonth = jan.plusMonths(1)), at(2026, 6, 1)))
    }

    @Test fun `the amount for a month is the latest change starting on or before it`() {
        val r = rule(amounts = listOf(RecurringAmount(jan, Money(100)), RecurringAmount(jan.plusMonths(3), Money(150))))
        assertEquals(Money(100), r.amountFor(jan))
        assertEquals(Money(100), r.amountFor(jan.plusMonths(2)))
        assertEquals(Money(150), r.amountFor(jan.plusMonths(3)))
        assertEquals(Money(150), r.amountFor(jan.plusMonths(9)))
    }

    @Test fun `salary on the 31st can count in the next month`() {
        val salary = rule(day = 31, type = TxnType.INCOME, nextMonth = true)
        val entry = RecurringSchedule.entryFor(salary, jan, zone, at(2026, 1, 31).toInstant())
        assertEquals(at(2026, 1, 31, 9).toInstant(), entry.occurredAt)
        assertEquals(jan.plusMonths(1), entry.attributedMonth)
        assertEquals(jan, entry.recurringMonth)
        // The setting means nothing for an expense.
        assertEquals(jan, RecurringSchedule.attributedMonth(rule(nextMonth = true), jan))
    }

    @Test fun `an entry carries the rule's details and link`() {
        val e = RecurringSchedule.entryFor(rule(), jan.plusMonths(1), zone, at(2026, 2, 5).toInstant())
        assertEquals(TxnSource.RECURRING, e.source)
        assertEquals(7L, e.recurringRuleId)
        assertEquals(Money(25_000_00), e.amount)
        assertEquals("Home loan EMI", e.merchant)
        assertEquals(14L, e.categoryId)
    }
}
