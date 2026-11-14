package app.hisaab.core.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class DatesTest {
    private val today = LocalDate.of(2026, 11, 7)

    @Test fun `relative day labels`() {
        assertEquals("Today", Dates.day(today, today))
        assertEquals("Yesterday", Dates.day(today.minusDays(1), today))
        assertEquals("Thu, 5 Nov", Dates.day(today.minusDays(2), today))
        assertEquals("Wed, 31 Dec 2025", Dates.day(LocalDate.of(2025, 12, 31), today))
    }

    /** Regression: a not-yet-loaded "today" placeholder crashed the add screen. */
    @Test fun `placeholder today does not crash`() {
        assertEquals("Sat, 7 Nov 2026", Dates.day(today, LocalDate.MIN))
    }
}
