package app.hisaab.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MoneyTest {

    @Test fun `arithmetic stays in minor units`() {
        assertEquals(Money(30), Money(10) + Money(20))
        assertEquals(Money(-10), Money(10) - Money(20))
        assertEquals(Money(1_000_001), listOf(Money(1), Money(1_000_000)).sum())
    }

    @Test(expected = ArithmeticException::class)
    fun `overflow throws instead of wrapping`() {
        Money(Long.MAX_VALUE) + Money(1)
    }

    @Test fun `formats INR with lakh grouping`() {
        assertEquals("₹0", MoneyFormat.format(Money(0)))
        assertEquals("₹999", MoneyFormat.format(Money(99_900)))
        assertEquals("₹1,000", MoneyFormat.format(Money(100_000)))
        assertEquals("₹1,23,456.50", MoneyFormat.format(Money(12_345_650)))
        assertEquals("₹1,00,00,000", MoneyFormat.format(Money(1_000_000_000)))
        assertEquals("-₹486.05", MoneyFormat.format(Money(-48_605)))
    }

    @Test fun `fraction shown only when needed unless forced`() {
        assertEquals("₹500", MoneyFormat.format(Money(50_000)))
        assertEquals("₹500.00", MoneyFormat.format(Money(50_000), alwaysShowFraction = true))
        assertEquals("₹0.01", MoneyFormat.format(Money(1)))
    }

    @Test fun `other currencies use thousands grouping and their own decimals`() {
        assertEquals("USD 1,234,567.89", MoneyFormat.format(Money(123_456_789), "USD"))
        assertEquals("JPY 1,500", MoneyFormat.format(Money(1_500), "JPY"))
        assertEquals("1,23,456", MoneyFormat.format(Money(12_345_600), showSymbol = false))
    }

    @Test fun `extreme values format without overflow`() {
        assertEquals("-₹92,23,37,20,36,85,47,758.08", MoneyFormat.format(Money(Long.MIN_VALUE)))
    }

    @Test fun `parses common inputs`() {
        assertEquals(Money(12_345_650), MoneyFormat.parse("1,23,456.5"))
        assertEquals(Money(49_900), MoneyFormat.parse("₹ 499"))
        assertEquals(Money(120_000), MoneyFormat.parse("Rs. 1200.00"))
        assertEquals(Money(120_000), MoneyFormat.parse("INR 1,200"))
        assertEquals(Money(50), MoneyFormat.parse(".5"))
        assertEquals(Money(500), MoneyFormat.parse("5."))
        assertEquals(Money(0), MoneyFormat.parse("0"))
        assertEquals(Money(1_500), MoneyFormat.parse("1500", "JPY"))
    }

    @Test fun `rejects invalid input`() {
        assertNull(MoneyFormat.parse(""))
        assertNull(MoneyFormat.parse("."))
        assertNull(MoneyFormat.parse("-5"))
        assertNull(MoneyFormat.parse("12.345"))
        assertNull(MoneyFormat.parse("1.5", "JPY"))
        assertNull(MoneyFormat.parse("abc"))
        assertNull(MoneyFormat.parse("1e5"))
        assertNull(MoneyFormat.parse("99999999999999999999"))
    }

    @Test fun `trailing zeros beyond allowed decimals are fine`() {
        assertEquals(Money(1_050), MoneyFormat.parse("10.5000"))
    }
}
