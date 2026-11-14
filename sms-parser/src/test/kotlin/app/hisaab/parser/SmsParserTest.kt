package app.hisaab.parser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** Sample alerts follow each bank's public format; account numbers, refs and names are made up. */
class SmsParserTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val received = ZonedDateTime.of(2026, 11, 7, 13, 30, 0, 0, zone)
    private val parser = SmsParser()

    private fun parse(sender: String, body: String, allowUnknown: Boolean = false, p: SmsParser = parser): ParsedSms =
        when (val r = p.parse(SmsMessage(sender, body, received.toInstant().toEpochMilli()), zone, allowUnknown)) {
            is ParseOutcome.Parsed -> r.sms
            is ParseOutcome.NotFinancial -> { fail("Expected a transaction but got ${r.reason} for: $body"); error("") }
        }

    private fun reject(sender: String, body: String, allowUnknown: Boolean = false): RejectReason =
        when (val r = parser.parse(SmsMessage(sender, body, received.toInstant().toEpochMilli()), zone, allowUnknown)) {
            is ParseOutcome.NotFinancial -> r.reason
            is ParseOutcome.Parsed -> { fail("Expected rejection but parsed ${r.sms}"); error("") }
        }

    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int, s: Int = 0) =
        LocalDateTime.of(y, mo, d, h, mi, s).atZone(zone).toInstant().toEpochMilli()

    // --- senders ---

    @Test fun `sender headers resolve to banks`() {
        assertEquals(Bank.HDFC, SenderResolver.resolve("AD-HDFCBK").bank)
        assertEquals(Bank.HDFC, SenderResolver.resolve("VM-HDFCBK-S").bank)
        assertEquals(Bank.SBI, SenderResolver.resolve("JD-SBIUPI-T").bank)
        assertEquals(Bank.AXIS, SenderResolver.resolve("axisbk").bank)
        assertTrue(SenderResolver.resolve("+919876543210").isPersonal)
        assertNull(SenderResolver.resolve("AD-AIRTEL").bank)
    }

    @Test fun `fingerprint ignores operator prefix and spacing but not content`() {
        val a = SmsFingerprint.of("AD-HDFCBK", "Sent Rs.500  from A/C *4521")
        assertEquals(a, SmsFingerprint.of("VM-HDFCBK-S", "sent rs.500 from a/c *4521\n"))
        assertNotEquals(a, SmsFingerprint.of("AD-HDFCBK", "Sent Rs.501 from A/C *4521"))
        assertEquals(64, a.length)
    }

    // --- HDFC ---

    @Test fun `hdfc upi sent`() {
        val p = parse("AD-HDFCBK", "Sent Rs.486.50\nFrom HDFC Bank A/C *4521\nTo SWIGGY\nOn 07/11/26\nRef 530912345678\nNot You?\nCall 18002586161/SMS BLOCK UPI to 7308080808")
        assertEquals("hdfc.upi_sent", p.templateId)
        assertEquals(Direction.DEBIT, p.direction)
        assertEquals(SmsKind.SPEND, p.kind)
        assertEquals(Channel.UPI, p.channel)
        assertEquals(48_650, p.amountMinor)
        assertEquals("4521", p.accountMask)
        assertEquals("Swiggy", p.merchant)
        assertEquals("530912345678", p.upiRef)
        assertEquals(Bank.HDFC, p.bank)
        assertEquals(received.toInstant().toEpochMilli(), p.occurredAtMillis)
        assertTrue(p.confidence >= 90)
    }

    @Test fun `hdfc credit card spend`() {
        val p = parse("VM-HDFCBK", "Spent Rs.1,250.00 From HDFC Bank Card x9876 At AMAZON PAY INDIA On 2026-11-06:21:14:10 Not You? Call 18002586161")
        assertEquals("hdfc.card_spent", p.templateId)
        assertEquals(125_000, p.amountMinor)
        assertEquals(AccountKind.CREDIT_CARD, p.accountKind)
        assertEquals("Amazon Pay India", p.merchant)
        assertEquals(at(2026, 11, 6, 21, 14, 10), p.occurredAtMillis)
    }

    @Test fun `hdfc upi credit is a plain credit`() {
        val p = parse("AD-HDFCBK", "Rs.5000.00 credited to HDFC Bank A/c XX4521 on 07-11-26 by a/c linked to VPA ramesh.k@okaxis (UPI Ref No 530912345679).")
        assertEquals(Direction.CREDIT, p.direction)
        assertEquals(SmsKind.CREDIT, p.kind)
        assertEquals("Ramesh K", p.merchant)
        assertEquals("530912345679", p.upiRef)
    }

    @Test fun `hdfc salary deposit`() {
        val p = parse("AD-HDFCBK", "Update! INR 90,000.00 deposited in HDFC Bank A/c XX4521 on 01-NOV-26 for NEFT Cr-HDFC0000001-ACME CORP-SALARY NOV. Avl bal INR 1,02,345.50. Cheque deposits in A/C are subject to clearing")
        assertEquals(SmsKind.SALARY, p.kind)
        assertEquals(9_000_000, p.amountMinor)
        assertEquals(10_234_550L, p.balanceMinor)
        assertEquals(at(2026, 11, 1, 12, 0), p.occurredAtMillis)
    }

    // --- SBI ---

    @Test fun `sbi upi debit without currency symbol`() {
        val p = parse("JD-SBIUPI", "Dear UPI user A/C X1234 debited by 50.0 on date 07Nov26 trf to ZEPTO MARKETPLA Refno 530912345680. If not u? call 1800111109. -SBI")
        assertEquals("sbi.upi_debit", p.templateId)
        assertEquals(5_000, p.amountMinor)
        assertEquals("1234", p.accountMask)
        assertEquals("Zepto Marketpla", p.merchant)
        assertEquals("530912345680", p.upiRef)
    }

    @Test fun `sbi upi credit`() {
        val p = parse("AD-SBIUPI", "Dear SBI UPI User, ur A/cX1234 credited by Rs500 on 07Nov26 by (Ref no 530912345681)")
        assertEquals(Direction.CREDIT, p.direction)
        assertEquals(50_000, p.amountMinor)
        assertEquals("530912345681", p.upiRef)
    }

    @Test fun `sbi credit card`() {
        val p = parse("VK-SBICRD", "Rs.649.00 spent on your SBI Credit Card ending 5678 at NETFLIX on 05/11/26. Trxn. not done by you? Report at https://sbicard.com/Dispute")
        assertEquals(AccountKind.CREDIT_CARD, p.accountKind)
        assertEquals("Netflix", p.merchant)
        assertEquals("5678", p.accountMask)
        assertEquals(at(2026, 11, 5, 12, 0), p.occurredAtMillis)
    }

    @Test fun `sbi neft transfer uses the generic extractor`() {
        val p = parse("AD-SBIINB", "Your A/C XXXXX1234 Debited INR 15,000.00 on 06/11/26 -Transferred to Mr. RAMESH KUMAR. Avl Balance INR 9,000.00-SBI")
        assertEquals("generic", p.templateId)
        assertEquals(1_500_000, p.amountMinor)
        assertEquals(900_000L, p.balanceMinor)
        assertEquals("1234", p.accountMask)
        assertEquals("Ramesh Kumar", p.merchant)
    }

    // --- ICICI ---

    @Test fun `icici upi debit`() {
        val p = parse("AX-ICICIB", "ICICI Bank Acct XX123 debited for Rs 240.00 on 07-Nov-26; ZOMATO credited. UPI:530912345682. Call 18002662 for dispute. SMS BLOCK 123 to 9215676766.")
        assertEquals("icici.upi_debit", p.templateId)
        assertEquals(Direction.DEBIT, p.direction)
        assertEquals("123", p.accountMask)
        assertEquals("Zomato", p.merchant)
        assertEquals("530912345682", p.upiRef)
    }

    @Test fun `icici card spend ignores the available limit`() {
        val p = parse("AX-ICICIT", "INR 1,500.00 spent using ICICI Bank Card XX9876 on 07-Nov-26 on IND*AMAZON. Avl Limit: INR 48,500.00. If not you, call 1800 2662/SMS BLOCK 9876 to 9215676766")
        assertEquals(150_000, p.amountMinor)
        assertEquals(4_850_000L, p.balanceMinor)
        assertEquals("Ind Amazon", p.merchant)
    }

    @Test fun `icici upi credit`() {
        val p = parse("AX-ICICIB", "Dear Customer, Acct XX123 is credited with Rs 2000.00 on 07-Nov-26 from RAMESH K. UPI:530912345683-ICICI Bank.")
        assertEquals(Direction.CREDIT, p.direction)
        assertEquals("Ramesh K", p.merchant)
    }

    // --- Axis ---

    @Test fun `axis multi-line upi debit`() {
        val p = parse("AD-AXISBK", "INR 350.00 debited\nA/c no. XX4567\n07-11-26, 13:05:10\nUPI/P2M/530912345684/BLINKIT\nNot you? SMS BLOCKUPI Cust ID to 919951860002\nAxis Bank")
        assertEquals("axis.upi_debit", p.templateId)
        assertEquals("Blinkit", p.merchant)
        assertEquals(at(2026, 11, 7, 13, 5, 10), p.occurredAtMillis)
    }

    @Test fun `axis card spend`() {
        val p = parse("AD-AXISBK", "Spent\nCard no. XX1111\nINR 799\n07-11-26 12:15:30\nSWIGGY INSTAMART\nAvl Lmt INR 50000\nSMS BLOCK 1111 to 919951860002, if not you - Axis Bank")
        assertEquals("axis.card_spent", p.templateId)
        assertEquals(79_900, p.amountMinor)
        assertEquals("Swiggy Instamart", p.merchant)
        assertEquals(AccountKind.CREDIT_CARD, p.accountKind)
    }

    // --- Others ---

    @Test fun `kotak upi sent to a vpa`() {
        val p = parse("VM-KOTAKB", "Sent Rs.120.00 from Kotak Bank AC X7890 to swiggy@icici on 07-11-26.UPI Ref 530912345685. Not you, https://kotak.com/KBANKT/Fraud")
        assertEquals("kotak.upi_sent", p.templateId)
        assertEquals("Swiggy", p.merchant)
    }

    @Test fun `phone number vpa is kept whole`() {
        val p = parse("VM-KOTAKB", "Received Rs.500.00 in your Kotak Bank AC X7890 from 9876543210@ybl on 07-11-26.UPI Ref:530912345686.")
        assertEquals(Direction.CREDIT, p.direction)
        assertEquals("9876543210@ybl", p.merchant)
    }

    @Test fun `idfc debit with balance`() {
        val p = parse("AD-IDFCFB", "Your A/C XXXXXXX1234 is debited by INR 300.00 on 07/11/26 11:05. New Bal: INR 10,000.00. UPI Ref:530912345687 - IDFC FIRST Bank")
        assertEquals(30_000, p.amountMinor)
        assertEquals(1_000_000L, p.balanceMinor)
        assertEquals(at(2026, 11, 7, 11, 5), p.occurredAtMillis)
    }

    @Test fun `bank of baroda dr and cr`() {
        val p = parse("AD-BOBTXN", "Rs.200.00 Dr. from A/C XXXXXX1234 and Cr. to swiggy@icici. Ref:530912345688. AvlBal:Rs5000.00(2026:11:07 13:22:11). Not you? Call 18005700-BOB")
        assertEquals("bob.upi_debit", p.templateId)
        assertEquals(Direction.DEBIT, p.direction)
        assertEquals("Swiggy", p.merchant)
        assertEquals(500_000L, p.balanceMinor)
    }

    @Test fun `pnb upi`() {
        val p = parse("BP-PNBSMS", "A/c XX1234 debited INR 500.00 Dt 07-11-26 10:20:11 thru UPI:530912345689.Bal INR 4,500.00 Not u?Fwd this SMS to 9264092640 to block UPI.-PNB")
        assertEquals("pnb.upi_debit", p.templateId)
        assertEquals(at(2026, 11, 7, 10, 20, 11), p.occurredAtMillis)
    }

    @Test fun `yes and indusind`() {
        assertEquals("Zomato", parse("AD-YESBNK", "INR 450.00 debited from A/c XX5678 on 07-NOV-2026 for UPI-530912345690-ZOMATO. Avl Bal INR 12,000.00. -YES BANK").merchant)
        assertEquals("Bigbasket", parse("AD-INDUSB", "Your A/C 1234XXXX5678 is debited by INR 600.00 towards UPI/530912345691/BIGBASKET. Avl Bal INR 8,000.00").merchant)
    }

    @Test fun `paytm payments bank`() {
        val p = parse("AD-PAYTMB", "Paid Rs.150 to Chai Point from Paytm Payments Bank a/c XX7777. UPI Ref: 530912345692.")
        assertEquals("Chai Point", p.merchant)
        assertEquals("7777", p.accountMask)
    }

    // --- classification ---

    @Test fun `refunds reversals failures atm charges interest`() {
        assertEquals(SmsKind.REFUND, parse("AD-HDFCBK", "Refund of Rs.299.00 from AMAZON credited to HDFC Bank Card x9876 on 06-11-26").kind)
        assertEquals(SmsKind.REVERSAL, parse("JD-SBIUPI", "Dear UPI user, Rs 50.00 debited from A/C X1234 on 06Nov26 is reversed. Refno 530912345680 -SBI").kind)
        assertEquals(SmsKind.FAILED, parse("AD-HDFCBK", "Txn of Rs.1000.00 from HDFC Bank A/C *4521 to ramesh@okaxis failed. Ref 530912345693").kind)
        val atm = parse("AD-SBIINB", "Rs.2000 withdrawn at SBI ATM S1NB000123 from A/c XX1234 on 07Nov26. Avl Bal Rs.7000")
        assertEquals(SmsKind.ATM_WITHDRAWAL, atm.kind)
        assertEquals(Channel.ATM, atm.channel)
        assertEquals(SmsKind.CHARGE, parse("AD-ICICIB", "Rs 59.00 debited from Acct XX123 towards SMS charges incl GST for Oct-26.").kind)
        assertEquals(SmsKind.INTEREST, parse("AD-SBIINB", "Interest of Rs.312.00 credited to your A/c XX1234 on 30/09/26.").kind)
        assertEquals(SmsKind.CASH_DEPOSIT, parse("AD-HDFCBK", "Cash deposit of Rs.5000 credited to HDFC Bank A/c XX4521 on 06-11-26").kind)
    }

    @Test fun `template layout implies the channel and refunds name the merchant`() {
        assertEquals(Channel.UPI, parse("AD-HDFCBK", "Sent Rs.10 From HDFC Bank A/C *4521 To SWIGGY On 07/11/26 Ref 530912345678").channel)
        assertEquals("Amazon", parse("AD-HDFCBK", "Refund of Rs.299.00 from AMAZON credited to HDFC Bank Card x9876 on 06-11-26").merchant)
    }

    @Test fun `credit card words don't flip the direction`() {
        val p = parse("AD-HDFCBK", "Rs.300 spent on HDFC Bank Credit Card xx9876 at UBER on 07-11-26")
        assertEquals(Direction.DEBIT, p.direction)
        assertEquals("Uber", p.merchant)
        assertEquals(AccountKind.CREDIT_CARD, p.accountKind)
    }

    // --- things that aren't transactions ---

    @Test fun `otp promo reminder and request messages are ignored`() {
        assertEquals(RejectReason.OTP, reject("AD-HDFCBK", "123456 is your OTP for txn of Rs.500.00 at AMAZON on HDFC Bank Card x9876. Do not share."))
        assertEquals(RejectReason.PROMOTIONAL, reject("AD-HDFCBK", "Congratulations! You are pre-approved for a loan of Rs.5,00,000. Apply now."))
        assertEquals(RejectReason.NOT_COMPLETED, reject("AD-HDFCBK", "Rs.1,500.00 will be debited from A/c XX4521 on 10-11-26 towards NETFLIX mandate."))
        assertEquals(RejectReason.NOT_COMPLETED, reject("AD-ICICIT", "Payment of Rs 12,340 for ICICI Credit Card XX9876 is due on 15-Nov-26. Min Amt Due Rs 617"))
        assertEquals(RejectReason.NOT_COMPLETED, reject("JD-SBIUPI", "ramesh@okaxis has requested money of Rs.500 from you on UPI. Approve in app to pay."))
    }

    @Test fun `personal and unknown senders are ignored unless pasted`() {
        val body = "Sent Rs.500 to you, check"
        assertEquals(RejectReason.PERSONAL_SENDER, reject("+919876543210", body))
        assertEquals(RejectReason.UNKNOWN_SENDER, reject("AD-SWIGGY", "Payment of Rs.486 received for your order. Enjoy!"))
        // An unknown business sender that names an account is trusted, with lower confidence.
        val wallet = parse("AD-MOBIKW", "Rs.200 debited from wallet A/c XX4444 at DMART")
        assertTrue(wallet.confidence < 80)
    }

    @Test fun `pasted text from any sender still parses, matching bank templates by layout`() {
        val p = parse("", "Sent Rs.486.50 From HDFC Bank A/C *4521 To SWIGGY On 07/11/26 Ref 530912345678", allowUnknown = true)
        assertEquals("hdfc.upi_sent", p.templateId)
        assertEquals(Bank.HDFC, p.bank)
    }

    @Test fun `messages without amount or direction`() {
        assertEquals(RejectReason.NO_DIRECTION, reject("AD-HDFCBK", "Your A/c XX4521 balance is Rs.10,000 as on 07-11-26"))
        assertEquals(RejectReason.NO_AMOUNT, reject("AD-HDFCBK", "An amount was debited from your card x9876 today"))
    }

    @Test fun `future and very old dates fall back to the received time`() {
        val now = received.toInstant().toEpochMilli()
        assertEquals(now, parse("AD-HDFCBK", "Sent Rs.10 From HDFC Bank A/C *4521 To X On 09/11/26 Ref 530912345678").occurredAtMillis)
        assertEquals(now, parse("AD-HDFCBK", "Sent Rs.10 From HDFC Bank A/C *4521 To X On 01/01/25 Ref 530912345678").occurredAtMillis)
    }

    // --- custom rules ---

    @Test fun `custom rules win and report problems`() {
        val rule = CustomRule(
            id = 7, name = "My Co-op Bank", senderRegex = "COOPBK",
            bodyRegex = """paid (?<amount>[\d,.]+) to (?<merchant>\w+) from (?<account>\d{4})""", direction = Direction.DEBIT,
        )
        val p = parse("AD-COOPBK", "You paid 1,234.50 to Grocer from 9988 today", p = SmsParser(listOf(rule)))
        assertEquals("custom:7", p.templateId)
        assertEquals(123_450, p.amountMinor)
        assertEquals("My Co-op Bank", p.institution)
        assertEquals("9988", p.accountMask)
        assertEquals("Grocer", p.merchant)

        assertNull(rule.problem())
        assertEquals("Message pattern needs an (?<amount>…) group", rule.copy(bodyRegex = "paid (\\d+)").problem())
        assertEquals("Message pattern isn't a valid regular expression", rule.copy(bodyRegex = "paid (?<amount>[").problem())
    }

    @Test fun `amounts are exact`() {
        assertEquals(12_345_650L, Extract.amountToMinor("1,23,456.50"))
        assertEquals(50L, Extract.amountToMinor("0.50"))
        assertEquals(1_000L, Extract.amountToMinor("10.000"))
        assertNull(Extract.amountToMinor("10.005"))
        assertNull(Extract.amountToMinor("0"))
        assertNull(Extract.amountToMinor("1.2.3"))
    }

    @Test fun `toString never includes the body`() {
        assertTrue("secret" !in SmsMessage("AD-HDFCBK", "secret body", 0).toString())
    }
}
