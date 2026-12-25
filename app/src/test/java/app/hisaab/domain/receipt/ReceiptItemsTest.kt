package app.hisaab.domain.receipt

import app.hisaab.core.model.BillLineKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

/** Made-up bills. Each row is "left:text | left:text"; a character is 10 wide and a row 20 high. */
class ReceiptItemsTest {

    private fun read(bill: String): ReceiptDraft {
        val lines = bill.trimIndent().lines().flatMapIndexed { row, text ->
            text.split(" | ").map { part ->
                val (left, words) = part.split(':', limit = 2)
                OcrLine(words, left.trim().toInt(), row * 40, left.trim().toInt() + words.length * 10, row * 40 + 20)
            }
        }
        return ReceiptParser.parse(lines, LocalDate.of(2026, 12, 25))
    }

    private fun ReceiptDraft.text() = lines.map { l ->
        val count = l.quantityMilli?.let { " x${it / 1000}" }.orEmpty()
        "${l.kind.name.first()} ${l.name}$count ${l.amount.minor}"
    }

    @Test fun `items, one tax line and rounding add up to the total`() {
        val d = read(
            """
            100:GREEN LEAF CAFE
            0:Item | 300:Qty | 400:Price | 500:Amount
            0:Paneer Tikka | 300:2 | 400:275.00 | 500:550.00
            0:Butter Roti | 300:3 | 400:30.00 | 500:90.00
            20:(plain)
            300:Sub Total | 500:640.00
            300:CGST @2.5 | 500:16.00
            300:SGST @2.5 | 500:16.00
            300:Round off | 500:-0.40
            300:Grand Total | 500:671.60
            """,
        )
        assertEquals(listOf("I Paneer Tikka x2 55000", "I Butter Roti (plain) x3 9000", "T Tax 3200", "C Rounding -40"), d.text())
        assertEquals(67_160L, d.amount?.minor)
    }

    @Test fun `tax already inside the prices isn't added again`() {
        val d = read(
            """
            100:CITY STORE
            0:Item | 300:Qty | 400:Rate | 500:Total
            0:Water Bottle | 300:1 | 400:20.00 | 500:20.00
            0:Biscuits | 300:2 | 400:10.00 | 500:20.00
            300:Total | 500:40.00
            0:Prices include tax
            300:CGST | 500:0.95
            300:SGST | 500:0.95
            """,
        )
        assertEquals(listOf("I Water Bottle x1 2000", "I Biscuits x2 2000"), d.text())
    }

    @Test fun `discount and service charge stay separate from tax`() {
        val d = read(
            """
            100:HILL VIEW DINER
            0:Description | 300:Qty | 400:Rate | 500:Amount
            0:Thali | 300:2 | 400:200.00 | 500:400.00
            300:Sub Total | 500:400.00
            300:Discount | 500:40.00
            300:S.C. 10% | 500:36.00
            300:GST 5% | 500:19.80
            300:Grand Total | 500:415.80
            """,
        )
        assertEquals(listOf("I Thali x2 40000", "T Tax 1980", "C Discount -4000", "C Service charge 3600"), d.text())
    }

    @Test fun `an item with less in its name isn't a discount`() {
        val d = read(
            """
            100:DESK WORLD
            0:Item | 300:Qty | 400:Rate | 500:Amount
            0:Wireless Mouse | 300:1 | 400:773.00 | 500:773.00
            0:Pen | 300:1 | 400:27.00 | 500:27.00
            300:Total | 500:800.00
            """,
        )
        assertEquals(listOf("I Wireless Mouse x1 77300", "I Pen x1 2700"), d.text())
    }

    @Test fun `numbers can be printed below the name, and no headings are needed when it adds up`() {
        val d = read(
            """
            100:HOME NEEDS
            0:CHOPPING BOARD
            0:8970669 | 300:1 X 19.00 | 500:19.00
            0:PACKING TAPE
            0:6935818 | 300:2 X 4.00 | 500:8.00
            0:TOTAL | 500:27.00
            """,
        )
        assertEquals(listOf("I Chopping Board x1 1900", "I Packing Tape x2 800"), d.text())
    }

    @Test fun `without headings, prices that don't add up aren't items`() {
        val d = read(
            """
            100:HOME NEEDS
            0:Opening balance | 500:19.00
            0:Closing balance | 500:8.00
            0:TOTAL | 500:500.00
            """,
        )
        assertEquals(emptyList<String>(), d.text())
        assertEquals(50_000L, d.amount?.minor)
    }

    @Test fun `with headings, items are kept even when one couldn't be read`() {
        val d = read(
            """
            100:GREEN LEAF CAFE
            0:Item | 300:Qty | 400:Price | 500:Amount
            0:Dal | 300:1 | 400:120.00 | 500:120.00
            0:Rice | 300:1 | 400:80.00
            300:Grand Total | 500:200.00
            """,
        )
        assertEquals("I Dal x1 12000", d.text().first())
        assertEquals(20_000L, d.amount?.minor)
    }

    @Test fun `a payment screenshot has no items`() {
        val d = read(
            """
            100:Paid to Asha Stores
            100:₹500.00
            100:UPI transaction ID 635812904417
            """,
        )
        assertEquals(emptyList<String>(), d.text())
        assertNull(d.lines.firstOrNull { it.kind == BillLineKind.TAX })
    }

    @Test fun `a discount printed with a minus below the subtotal counts`() {
        val d = read(
            """
            100:CITY STORE
            0:Item | 300:Qty | 400:Rate | 500:Amount
            0:Rice Bag | 300:1 | 400:300.00 | 500:300.00
            0:Toor Dal | 300:1 | 400:200.00 | 500:200.00
            300:Sub Total | 500:500.00
            300:Discount | 500:-50.00
            300:Grand Total | 500:450.00
            """,
        )
        assertEquals(listOf("I Rice Bag x1 30000", "I Toor Dal x1 20000", "C Discount -5000"), d.text())
    }

    @Test fun `names that begin like a discount or a total are still items`() {
        val d = read(
            """
            100:CITY STORE
            0:Item | 300:Qty | 400:Rate | 500:Amount
            0:Off White Kurta | 300:1 | 400:799.00 | 500:799.00
            0:Round Neck Tee | 300:2 | 400:100.00 | 500:200.00
            0:Net Bag | 300:1 | 400:50.00 | 500:50.00
            0:Taxi Toy | 300:1 | 400:60.00 | 500:60.00
            0:Disc Brake Pad | 300:1 | 400:450.00 | 500:450.00
            0:Discount | 300:1 | 400:59.00 | 500:59.00
            300:Net Amount | 500:1500.00
            """,
        )
        assertEquals(
            listOf("I Off White Kurta x1 79900", "I Round Neck Tee x2 20000", "I Net Bag x1 5000", "I Taxi Toy x1 6000", "I Disc Brake Pad x1 45000", "C Discount -5900"),
            d.text(),
        )
    }

    @Test fun `a weight printed to the gram is the quantity`() {
        val d = read(
            """
            100:FRESH MART
            0:Item | 300:Qty | 400:Rate | 500:Amount
            0:Onion | 300:1.250 | 400:40.00 | 500:50.00
            0:Tomato | 300:0.500 | 400:90.00 | 500:45.00
            300:Total | 500:95.00
            """,
        )
        assertEquals(listOf(1250L, 500L), d.lines.map { it.quantityMilli })
    }

    @Test fun `the charge that matches exactly is chosen over one that needs rounding`() {
        val d = read(
            """
            100:CITY STORE
            0:Item | 300:Qty | 400:Rate | 500:Amount
            0:Rice Bag | 300:1 | 400:300.00 | 500:300.00
            300:Sub Total | 500:300.00
            300:Delivery | 500:20.50
            300:GST | 500:20.00
            300:Grand Total | 500:320.00
            """,
        )
        assertEquals(listOf("I Rice Bag x1 30000", "T Tax 2000"), d.text())
    }

    @Test fun `an absurdly large amount isn't an item`() {
        val d = read(
            """
            100:CITY STORE
            0:Item | 300:Qty | 400:Rate | 500:Amount
            0:Rice Bag | 300:1 | 400:300.00 | 500:300.00
            0:Toor Dal | 300:1 | 400:1.00 | 500:900000000000000.00
            300:Grand Total | 500:300.00
            """,
        )
        assertEquals(listOf("I Rice Bag x1 30000"), d.text())
    }

    @Test fun `a space after a thousands comma doesn't cut the amount`() {
        fun total(text: String) = read("100:CITY STORE\n0:Bill Date | 300:Nov 5, 2026\n0:Grand Total | 300:$text").also { assertEquals(LocalDate.of(2026, 11, 5), it.date) }.amount?.minor
        assertEquals(125_000L, total("1, 250.00"))
        assertEquals(12_500_000L, total("1, 25, 000.00"))
        assertEquals(125_000L, total("₹1, 250"))
    }

    @Test fun `totals printed in one line aren't an item`() {
        val d = read(
            """
            100:CITY STORE
            0:Item | 300:Qty | 400:Rate | 900:Amount
            0:Rice Bag | 300:1 | 400:112.00 | 900:112.00
            0:Gross 120.00 Disc 20.00 CGST 6.00 SGST 6.00 Net Amt | 900:112.00
            """,
        )
        assertEquals(listOf("I Rice Bag x1 11200"), d.text())
    }
}
