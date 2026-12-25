package app.hisaab.domain.transactions

import app.hisaab.core.model.BillLine
import app.hisaab.core.model.Money
import app.hisaab.core.model.Transaction
import app.hisaab.core.model.TxnStatus
import app.hisaab.core.model.TxnType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class AlreadyRecordedTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val day = LocalDate.of(2026, 12, 22)
    private val scanned = ScannedPayment(TxnType.EXPENSE, Money(165_700), "INR", day, "Ganesh Farshan", null)

    private fun entry(minor: Long = 165_700, date: LocalDate = day, shop: String? = "ganesh farsan Pune", ref: String? = null, id: Long = 1) =
        Transaction(id = id, type = TxnType.EXPENSE, amount = Money(minor), categoryId = 1, merchant = shop, occurredAt = date.atTime(20, 0).atZone(zone).toInstant(), zoneId = zone, upiRef = ref)

    private fun found(vararg entries: Transaction, by: ScannedPayment = scanned) = by.findIn(entries.toList())?.single?.id

    @Test fun `the same amount that day matches whatever the name`() {
        assertEquals(1L, found(entry(shop = null)))
        assertEquals(1L, found(entry(shop = "Snacks")))
    }

    @Test fun `paise dropped by hand still match, a rupee doesn't`() {
        assertEquals(1L, found(entry(), by = scanned.copy(amount = Money(165_660))))
        assertNull(found(entry(165_800)))
    }

    @Test fun `another day needs a similar shop name and stays within three days`() {
        assertEquals(1L, found(entry(date = day.plusDays(3))))
        assertEquals(1L, found(entry(date = day.minusDays(3))))
        assertNull(found(entry(date = day.plusDays(4))))
        assertNull(found(entry(date = day.plusDays(1), shop = "Snacks")))
        assertNull(found(entry(date = day.plusDays(1), shop = null)))
        assertNull("a common word isn't a name", found(entry(date = day.plusDays(1), shop = "City Traders"), by = scanned.copy(merchant = "Patwa Traders")))
    }

    @Test fun `the closest entry wins, and a reference beats everything`() {
        assertEquals(2L, found(entry(date = day.plusDays(1)), entry(shop = "Snacks", id = 2)))
        assertEquals(2L, found(entry(shop = "Snacks"), entry(id = 2)))
        assertEquals(2L, found(entry(), entry(100, ref = "635812904417", id = 2), by = scanned.copy(upiRef = "635812904417")))
    }

    private val parts = listOf(7_892L, 23_810, 10_952, 24_762, 10_476, 10_952, 9_524, 10_476, 37_904, 18_952)
        .mapIndexed { i, minor -> entry(minor, shop = null, id = i + 1L) }
    private val withLines = scanned.copy(lines = parts.map { BillLine("Item", it.amount) })

    @Test fun `a bill entered item by item in a group is found by its total`() {
        val grouped = parts.map { it.copy(groupId = 5) }
        val found = scanned.findIn(grouped)!!
        assertEquals(10, found.entries.size)
        assertEquals(5L, found.groupId)
        assertNull(scanned.findIn(grouped.drop(1)))
        assertNull("another day", scanned.copy(date = day.plusDays(1)).findIn(grouped))
    }

    @Test fun `without a group, or among other spending, it is found by its items`() {
        assertEquals(10, withLines.findIn(parts)!!.entries.size)
        val trip = (parts + entry(50_000, id = 11)).map { it.copy(groupId = 5) }
        assertEquals((1L..10L).toSet(), withLines.findIn(trip)!!.entries.map { it.id }.toSet())
        assertNull("a few equal prices aren't the bill", withLines.findIn(parts.take(3)))
        assertEquals("one whole entry comes first", 12L, withLines.findIn(parts + entry(id = 12))!!.single?.id)
    }

    @Test fun `ignored entries, other types and unread amounts don't match`() {
        assertNull(found(entry().copy(status = TxnStatus.IGNORED)))
        assertNull(found(entry(), by = scanned.copy(type = TxnType.INCOME)))
        assertNull(found(entry(), by = scanned.copy(amount = null)))
    }
}
