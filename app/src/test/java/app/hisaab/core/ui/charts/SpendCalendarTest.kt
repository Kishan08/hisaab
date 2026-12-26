package app.hisaab.core.ui.charts

import app.hisaab.core.model.Money
import org.junit.Assert.assertEquals
import org.junit.Test

class SpendCalendarTest {
    private fun levels(vararg rupees: Long) = heatLevels(rupees.map { Money(it * 100) })

    @Test fun `days without spending, or with net refunds, stay blank`() {
        assertEquals(listOf(0, 0, 0), levels(0, -50, 0))
        assertEquals(listOf(0, 4), levels(0, 10))
    }

    @Test fun `spending days are shaded by quarter`() = assertEquals(listOf(1, 2, 3, 4), levels(10, 20, 30, 40))

    @Test fun `one very large day does not flatten the rest`() = assertEquals(listOf(1, 2, 3, 4), levels(100, 200, 300, 90_000))

    @Test fun `equal days share a shade`() = assertEquals(listOf(4, 4, 4), levels(50, 50, 50))
}
