package app.hisaab.domain.receipt

import app.hisaab.core.model.Money
import app.hisaab.core.model.PaymentMethod
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

class ReceiptParserTest {
    private val today = LocalDate.of(2026, 12, 25)

    /** Each entry is a row; "|" separates pieces that are apart on the page. A row starting with "#" is large print. */
    private fun page(vararg rows: String, marks: Map<Int, RupeeMark> = emptyMap()): List<OcrLine> = rows.flatMapIndexed { i, row ->
        val big = row.startsWith("#")
        val h = if (big) 90 else 30
        val top = i * 100
        row.removePrefix("#").split("|").mapIndexed { p, text ->
            OcrLine(text, p * 400, top, p * 400 + 300, top + h, if (p == 0) listOfNotNull(marks[i]) else emptyList())
        }
    }

    private fun parse(vararg rows: String, marks: Map<Int, RupeeMark> = emptyMap()) = ReceiptParser.parse(page(*rows, marks = marks), today)

    private fun upi(amount: String, sign: RupeeSign?) = parse(
        "To SHARMA KIRANA STORE", "#$amount", "Completed", "24 Dec 2026, 7:42 pm", "HDFC Bank 4821",
        "UPI transaction ID", "635812904417", "sharmakirana@okaxis",
        marks = sign?.let { mapOf(1 to RupeeMark(0, it)) }.orEmpty(),
    )

    @Test fun `payment app screen`() {
        val d = upi("500", RupeeSign.BEFORE)
        assertEquals(Money(50_000), d.amount)
        assertTrue(d.amountOptions.isEmpty())
        assertEquals(LocalDate.of(2026, 12, 24), d.date)
        assertEquals(LocalTime.of(19, 42), d.time)
        assertEquals("Sharma Kirana Store", d.merchant)
        assertEquals(PaymentMethod.UPI, d.paymentMethod)
        assertEquals("635812904417", d.upiRef)
        assertNull(d.warning)
    }

    @Test fun `a rupee sign misread as a digit is removed, and the raw reading stays on offer`() {
        val d = upi("2500", RupeeSign.REPLACED)
        assertEquals(Money(50_000), d.amount)
        assertEquals(listOf(Money(250_000)), d.amountOptions)
        assertEquals(Money(124_950), upi("21,249.50", RupeeSign.REPLACED).amount)
        assertEquals(Money(8_000), upi("F80", RupeeSign.REPLACED).amount)
    }

    @Test fun `weak evidence leaves the amount blank and offers both`() {
        val d = upi("2500", RupeeSign.MAYBE_REPLACED)
        assertNull(d.amount)
        assertEquals(listOf(Money(50_000), Money(250_000)), d.amountOptions)
    }

    @Test fun `a second print of the amount settles a doubtful reading`() {
        fun d(other: String) = parse("#2500", "Paid to Ravi Stores", "Total paid|$other.00", marks = mapOf(0 to RupeeMark(0, RupeeSign.MAYBE_REPLACED)))
        assertEquals(Money(50_000), d("500").amount)
        assertEquals(Money(250_000), d("2500").amount)
    }

    @Test fun `restaurant bill uses the grand total`() {
        val d = parse(
            "#ANNAPURNA RESTAURANT", "12 MG Road, Pune 411001", "GSTIN: 27ABCDE1234F1Z5", "Bill No: 1042|Date: 24/12/2026",
            "Masala Dosa 2|180.00", "Filter Coffee 2|90.00", "Sub Total|270.00", "CGST 2.5%|6.75", "SGST 2.5%|6.75",
            "Grand Total|283.50", "Cash received|300.00", "Change|16.50",
        )
        assertEquals(Money(28_350), d.amount)
        assertEquals(LocalDate.of(2026, 12, 24), d.date)
        assertEquals("Annapurna Restaurant", d.merchant)
        assertEquals(PaymentMethod.CASH, d.paymentMethod)
    }

    @Test fun `several amounts on one line each keep their own label`() {
        val d = parse("G.Amt. 707.10 Ds. Amt. 14.14 CGST Amt. 41.58 SGST Amt. 41.58 Net. Amt.. 776. 00")
        assertEquals(Money(77_600), d.amount)
    }

    @Test fun `total with quantity and savings around it`() {
        val d = parse("DMART", "Total Qty: 23", "Total|Rs. 1,126/-", "You saved|210.00", "MRP Total|1,336.00")
        assertEquals(Money(112_600), d.amount)
    }

    @Test fun `the final total wins over tax-inclusive notes and earlier totals`() {
        assertEquals(Money(2_660), parse("TakeOut Total (incl GST)|26.60", "Total Rounded|26.60", "Cash Tendered|100.00", "Change|73.40", "TOTAL INCLUDES 6% GST|1.51").amount)
        assertEquals(Money(1_872_900), parse("Billed Amount|19249.46", "Total Discount|520.66", "Net Amount|18728.80", "Round Off|0.20", "Total Amount|18729").amount)
        assertEquals(Money(6_030), parse("total amt|RM|60.31", "Rounding adj|-0.01", "total rounded|RM 60.30", "CASH|RM|70.30").amount)
        assertEquals(Money(11_246), parse("Total (RM):|112.46", "GST SUMMARY", "Total|106.10|6.37").amount)
        assertEquals(Money(77_600), parse("IGST Amt. 0.00 Cr.Note Net. Amt.|776.00").amount)
    }

    @Test fun `shop name beside other headings`() {
        assertEquals("Om Traders", parse("OM TRADERS|TAX INVOICE", "390, APMC Yard, Lucknow - 215054", "GSTIN: 09BLVCU4287M1ZH", "State: Uttar Pradesh, Code: 09").merchant)
    }

    @Test fun `a large bare number is offered, not assumed`() {
        assertEquals(listOf(Money(50_000)), upi("500", null).amountOptions)
        assertNull(upi("500", null).amount)
        assertEquals(Money(2_660), parse("#1950", "Burger Point", "Total|26.60").amount)
    }

    @Test fun `the word amount alone needs a rupee sign`() {
        assertEquals(Money(50_000), parse("Amount: Rs. 500").amount)
        assertNull(parse("Amt.|6.00", "Tablets|1466.00").amount)
    }

    @Test fun `shop name without its tagline or brackets`() {
        assertEquals("Mohan Sweets", parse("Since 1950", "MOHAN SWEETS PVT. LTD.", "Plot 5, Station Road").merchant)
        assertEquals("Garden Restaurant", parse("(GARDEN RESTAURANT)", "Name:").merchant)
    }

    @Test fun `fuel slip`() {
        val d = parse(
            "City Fuels", "Preset Type: Amount", "Rate(Rs/L) :|104.00", "Volume(L)|00004.81", "Amount(Rs) :00500,00",
            "Atot: 07650346902.58", "Date : 09/11/26 Time: 09:09",
        )
        assertEquals(Money(50_000), d.amount)
        assertEquals(LocalTime.of(9, 9), d.time)
    }

    @Test fun `a vague label doesn't beat a larger number`() {
        val d = parse("City Medicals", "Amt:|6.00", "Strips|1466.07")
        assertNull(d.amount)
        assertTrue(Money(146_607) in d.amountOptions)
    }

    @Test fun `amount rounded after the total`() {
        assertEquals(Money(40_400), parse("Total|403.74", "Round off|0.26", "404.00").amount)
        assertEquals(Money(40_400), parse("Total|403.74", "Round off|0.26", "Net Total|404.00").amount)
    }

    @Test fun `total of the tax table isn't the bill's`() {
        assertEquals(Money(8_090), parse("Total Sales (Inclusive of GST) :|80.90", "GST Summary", "SR|80.91", "Total:|80.91").amount)
    }

    @Test fun `gross amount counts when there is no net amount`() {
        assertEquals(Money(213_400), parse("Sub Total|1660.00", "Gross Amount|2134.00").amount)
        assertEquals(Money(62_772), parse("Gross Amount :|505.00", "Net Amount :|627.72").amount)
    }

    @Test fun `month first with an apostrophe year`() {
        assertEquals(LocalDate.of(2026, 5, 31), parse("Cafe", "May31'26 09:19PM").date)
    }

    @Test fun `labelled time beats a number beside the date`() {
        assertEquals(LocalTime.of(20, 46), parse("Date:05-08-2026", "Station 10:01|Time:08:46:09 PM").time)
    }

    @Test fun `card slip`() {
        val d = parse("ABC Bank", "LAKESIDE STORES LTD", "CARD TYPE : VISA CARD", "AMT|755.00")
        assertEquals("Lakeside Stores", d.merchant)
        assertEquals(Money(75_500), d.amount)
        assertTrue(d.someCard)
    }

    @Test fun `words around the shop name`() {
        assertEquals("Lake Hospitality", parse("M/s Lake Hospitality").merchant)
        assertEquals("Lotus Bhavan", parse("LOTUS BHAVAN A/C").merchant)
        assertEquals("Garden Restaurant", parse("*PARCEL*", "GARDEN RESTAURANT", "A Unit of Green Foods").merchant)
    }

    @Test fun `bank details at the foot aren't the payment method`() {
        assertNull(parse("City Traders", "Net Amount|500.00", "NEFT No : ABCD0000011").paymentMethod)
    }

    @Test fun `on a bill, To is the customer and not the shop`() {
        assertEquals("Mohan Sweets", parse("TO", "Since 1950", "MOHAN SWEETS", "GST NO: 24ABCDE1234F1Z5", "To: Ravi Kumar").merchant)
        assertEquals("Ravi Kumar", parse("To", "Ravi Kumar", "#500").merchant)
    }

    @Test fun `a card without its kind is left for the user to choose`() {
        val d = parse("City Cafe", "Grand Total|90.00", "Paid via Card")
        assertNull(d.paymentMethod)
        assertTrue(d.someCard)
        assertEquals(PaymentMethod.DEBIT_CARD, parse("Paid by Debit Card").paymentMethod)
        assertFalse(parse("Loyalty card no 12", "Paid by cash").someCard)
    }

    @Test fun `label above its value`() {
        assertEquals(Money(45_000), parse("City Clinic", "Amount paid", "Rs 450").amount)
    }

    @Test fun `without a total the amounts are only offered`() {
        val d = parse("Corner Shop", "Tea|20.00", "Samosa|35.00")
        assertNull(d.amount)
        assertEquals(listOf(Money(3_500), Money(2_000)), d.amountOptions)
    }

    @Test fun `phone and reference numbers are never amounts`() {
        val d = parse("Corner Shop", "Ph 9876543210", "Bill No 20417", "GSTIN 27ABCDE1234F1Z5")
        assertNull(d.amount)
        assertTrue(d.amountOptions.isEmpty())
    }

    @Test fun `dates are day first, and future or expiry dates are ignored`() {
        assertEquals(LocalDate.of(2026, 5, 4), parse("Date: 04/05/2026").date)
        assertEquals(LocalDate.of(2026, 12, 3), parse("Dec 3, 2026").date)
        assertEquals(LocalDate.of(2026, 12, 3), parse("Exp 01/11/2026", "Dt. 03-12-26").date)
        assertNull(parse("24/12/2027").date)
        assertNull(parse("Open 10:00 to 22:00").time)
    }

    @Test fun `payments that aren't a finished expense are flagged`() {
        assertEquals(ReceiptWarning.FAILED, parse("Payment failed", "#500").warning)
        assertEquals(ReceiptWarning.PENDING, parse("Processing", "#500").warning)
        val received = parse("Received from", "Asha Rao", "#500")
        assertEquals(ReceiptWarning.RECEIVED, received.warning)
        assertEquals("Asha Rao", received.merchant)
        assertNull(parse("If your payment failed but money was debited, it is returned in 3 days").warning)
    }

    @Test fun `a count beside the total isn't the amount`() {
        listOf("Total|5|340.00", "Grand Total|5|340.00", "Total|5|340", "Total|5.00|340.00", "Total 5 items|340.00").forEach {
            assertEquals(it, Money(34_000), parse("City Cafe", "Tea|2|40.00", it).amount)
        }
        assertEquals(Money(34_000), parse("City Cafe", "Total|340").amount)
    }

    @Test fun `payment terms aren't the amount`() {
        assertEquals(Money(34_000), parse("City Traders", "Net Amount|340.00", "Amount payable within 7 days").amount)
        assertEquals(Money(34_000), parse("City Traders", "Net Amount|340.00", "Amount payable by 5 January").amount)
    }

    @Test fun `a due date beside the bill's date`() {
        val billed = LocalDate.of(2026, 12, 20)
        assertEquals(billed, parse("Invoice Date: 20/12/2026|Due Date: 24/12/2026").date)
        assertEquals(billed, parse("Due Date: 24/12/2026|Invoice Date: 20/12/2026").date)
        assertNull(parse("Due Date: 24/12/2026").date)
    }

    @Test fun `nothing readable`() {
        assertTrue(ReceiptParser.parse(emptyList(), today).isEmpty)
        assertTrue(parse("~~", "..").isEmpty)
    }
}
