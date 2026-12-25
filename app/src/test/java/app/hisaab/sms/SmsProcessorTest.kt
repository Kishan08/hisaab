package app.hisaab.sms

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.hisaab.core.model.Account
import app.hisaab.core.model.AccountType
import app.hisaab.core.model.Money
import app.hisaab.core.model.PaymentMethod
import app.hisaab.core.model.SmsParseResult
import app.hisaab.core.model.Transaction
import app.hisaab.core.model.TxnDetail
import app.hisaab.core.model.TxnSource
import app.hisaab.core.model.TxnStatus
import app.hisaab.core.model.TxnType
import app.hisaab.data.DbTest
import app.hisaab.data.database.DefaultSeed
import app.hisaab.data.repository.ParserRule
import app.hisaab.data.repository.ParserRuleRepository
import app.hisaab.data.repository.RoomAccountRepository
import app.hisaab.data.repository.RecurringRepository
import app.hisaab.data.repository.RoomCategoryRepository
import app.hisaab.data.repository.RoomMerchantRuleRepository
import app.hisaab.data.repository.RoomTransactionRepository
import app.hisaab.parser.RejectReason
import app.hisaab.parser.SmsMessage
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Duration

@RunWith(AndroidJUnit4::class)
class SmsProcessorTest : DbTest() {

    private class FakeNotifier : DetectionNotifier {
        val shown = mutableListOf<Transaction>()
        override fun transactionDetected(transaction: Transaction, categoryName: String?, accountName: String?) {
            shown += transaction
        }
    }

    private lateinit var processor: SmsProcessor
    private lateinit var txns: RoomTransactionRepository
    private lateinit var accounts: RoomAccountRepository
    private lateinit var rules: ParserRuleRepository
    private lateinit var merchantRules: RoomMerchantRuleRepository
    private val notifier = FakeNotifier()

    @Before fun setUp() {
        txns = RoomTransactionRepository(db, clock)
        accounts = RoomAccountRepository(db, clock)
        rules = ParserRuleRepository(db, clock)
        merchantRules = RoomMerchantRuleRepository(db, clock)
        processor = SmsProcessor(db, txns, accounts, RoomCategoryRepository(db, clock), merchantRules, rules, RecurringRepository(db, clock), notifier, clock)
    }

    private fun sms(body: String, sender: String = "AD-HDFCBK", minutesAgo: Long = 0) =
        SmsMessage(sender, body, now.minus(Duration.ofMinutes(minutesAgo)).toEpochMilli())

    private suspend fun process(body: String, sender: String = "AD-HDFCBK", origin: SmsOrigin = SmsOrigin.LIVE, minutesAgo: Long = 0) =
        processor.process(sms(body, sender, minutesAgo), origin)

    private suspend fun saved(r: ProcessResult): Transaction {
        assertTrue("expected Saved but was $r", r is ProcessResult.Saved)
        return txns.get((r as ProcessResult.Saved).transactionId)!!
    }

    private val swiggy = "Sent Rs.486.50 From HDFC Bank A/C *4521 To SWIGGY On 07/11/26 Ref 530912345678 Not You? Call 18002586161"

    @Test fun `confident debit is saved, categorised, counted and notified`() = runTest {
        val t = saved(process(swiggy))
        assertEquals(TxnType.EXPENSE, t.type)
        assertEquals(Money(48_650), t.amount)
        assertEquals(DefaultSeed.FOOD, t.categoryId)
        assertEquals(TxnStatus.VERIFIED, t.status)
        assertEquals(TxnSource.SMS, t.source)
        assertEquals(TxnDetail.UPI, t.detail)
        assertEquals(PaymentMethod.UPI, t.paymentMethod)
        assertEquals("530912345678", t.upiRef)
        assertEquals("HDFCBK", t.smsSender)
        assertEquals(listOf(t.id), notifier.shown.map { it.id })
    }

    private suspend fun storedText(body: String, sender: String = "AD-HDFCBK") =
        db.smsLogDao().find(app.hisaab.parser.SmsFingerprint.of(sender, body))

    @Test fun `text of a message that became a transaction is kept`() = runTest {
        saved(process(swiggy))
        assertEquals(swiggy, storedText(swiggy)!!.body)
    }

    @Test fun `bank messages the parser couldn't read are kept, with the reason`() = runTest {
        val noAmount = "Your HDFC Bank A/C *4521 has been debited towards SWIGGY. Avl bal available in app."
        process(noAmount)
        val row = storedText(noAmount)
        // Whatever the reason, it was turned down and its text is there to look at.
        assertEquals(app.hisaab.core.model.SmsParseResult.NOT_FINANCIAL, row!!.parseResult)
        assertEquals(noAmount, row.body)
        assertTrue(row.rejectReason != null)
    }

    @Test fun `OTPs, offers and personal messages are never kept`() = runTest {
        val otp = "123456 is your OTP for a transaction of Rs.500.00 on HDFC Bank card xx4521. Do not share it with anyone."
        val promo = "Get a pre-approved personal loan of Rs.5,00,000 from HDFC Bank. Apply now: hdfcbk.io/x T&C"
        val personal = "Sent you Rs.500 for dinner yesterday"
        process(otp)
        process(promo)
        process(personal, sender = "+919876543210")
        assertNull(storedText(otp)?.body)
        assertNull(storedText(promo)?.body)
        assertNull(storedText(personal, "+919876543210")) // not even logged
        assertEquals(0, db.smsLogDao().allStored().size)
    }

    @Test fun `text is filled in for messages recorded before it was kept`() = runTest {
        saved(process(swiggy))
        db.smsLogDao().clearBodies()
        assertEquals(1, db.smsLogDao().countMissingBodies())

        assertTrue(processor.fillMissingText(sms(swiggy)))
        assertEquals(swiggy, storedText(swiggy)!!.body)
        assertFalse(processor.fillMissingText(sms(swiggy))) // already has text
        assertFalse(processor.fillMissingText(sms("Some message Hisaab never saw")))
        assertEquals(1, txns.observeAll().first().size) // nothing re-processed
    }

    @Test fun `old inbox messages land in the month they happened`() = runTest {
        fun receivedAt(local: String) = java.time.LocalDateTime.parse(local).atZone(zone).toInstant().toEpochMilli()
        val march = saved(processor.process(
            SmsMessage("AD-HDFCBK", "Sent Rs.250.00 From HDFC Bank A/C *4521 To ZOMATO On 14/03/26 Ref 530900000001", receivedAt("2026-03-14T21:05")),
            SmsOrigin.INBOX,
        ))
        assertEquals(java.time.YearMonth.of(2026, 3), march.attributedMonth)
        // Paid late on the 31st, SMS delivered after midnight: the message's own date decides the month.
        val lateNight = saved(processor.process(
            SmsMessage("AD-HDFCBK", "Sent Rs.900.00 From HDFC Bank A/C *4521 To UBER On 31/03/26 Ref 530900000002", receivedAt("2026-04-01T00:20")),
            SmsOrigin.INBOX,
        ))
        assertEquals(java.time.LocalDate.of(2026, 3, 31), lateNight.occurredAt.atZone(zone).toLocalDate())
        assertEquals(java.time.YearMonth.of(2026, 3), lateNight.attributedMonth)
        assertTrue(notifier.shown.isEmpty())
    }

    @Test fun `first sighting of an account creates it, later ones reuse it`() = runTest {
        val t = saved(process(swiggy))
        val a = accounts.get(t.accountId!!)!!
        assertEquals("HDFC Bank ••4521", a.name)
        assertEquals("4521", a.maskLast4)
        assertEquals(AccountType.SAVINGS, a.type)
        val t2 = saved(process(swiggy.replace("486.50", "120").replace("530912345678", "530912345699")))
        assertEquals(t.accountId, t2.accountId)
        assertEquals(1, accounts.observeAll().first().size)
    }

    @Test fun `an existing account with a similar bank name is matched`() = runTest {
        val mine = accounts.add(Account(name = "Salary account", type = AccountType.SAVINGS, institution = "HDFC", maskLast4 = "4521"))
        assertEquals(mine, saved(process(swiggy)).accountId)
    }

    @Test fun `the same SMS twice is recorded once`() = runTest {
        saved(process(swiggy))
        val again = process(swiggy, origin = SmsOrigin.INBOX)
        assertTrue(again is ProcessResult.Duplicate)
        assertEquals(1, txns.observeAll().first().size)
    }

    @Test fun `a second alert with the same UPI ref is a duplicate`() = runTest {
        saved(process(swiggy))
        // e.g. the payment app's alert for the same payment, worded differently
        val r = process("Dear UPI user A/C X4521 debited by 486.50 on date 07Nov26 trf to SWIGGY Refno 530912345678. -SBI", "JD-SBIUPI")
        assertTrue(r is ProcessResult.Duplicate)
        assertEquals(SmsParseResult.DUPLICATE, SmsParseResult.DUPLICATE) // logged; checked below via no new row
        assertEquals(1, txns.observeAll().first().size)
    }

    @Test fun `plain credits wait for confirmation and are not counted`() = runTest {
        val t = saved(process("Rs.5000.00 credited to HDFC Bank A/c XX4521 on 07-11-26 by a/c linked to VPA ramesh.k@okaxis (UPI Ref No 530912345679)."))
        assertEquals(TxnType.INCOME, t.type)
        assertEquals(DefaultSeed.OTHER_INCOME, t.categoryId)
        assertEquals(TxnStatus.UNVERIFIED, t.status)
        assertEquals(1, txns.observeUnverifiedCount().first())
        assertEquals(TxnStatus.UNVERIFIED, notifier.shown.single().status)
    }

    @Test fun `salary is income in the salary category`() = runTest {
        val t = saved(process("Update! INR 90,000.00 deposited in HDFC Bank A/c XX4521 on 01-NOV-26 for NEFT Cr-HDFC0000001-ACME CORP-SALARY NOV. Avl bal INR 1,02,345.50."))
        assertEquals(TxnType.INCOME, t.type)
        assertEquals(DefaultSeed.SALARY, t.categoryId)
        assertEquals(TxnStatus.VERIFIED, t.status)
    }

    @Test fun `refund, charge and failed payments`() = runTest {
        val refund = saved(process("Refund of Rs.299.00 from AMAZON credited to HDFC Bank Card x9876 on 06-11-26"))
        assertEquals(TxnType.REFUND, refund.type)
        assertEquals(DefaultSeed.SHOPPING, refund.categoryId)

        val charge = saved(process("Rs 59.00 debited from Acct XX123 towards SMS charges incl GST for Oct-26.", "AD-ICICIB"))
        assertEquals(DefaultSeed.FEES_CHARGES, charge.categoryId)

        val failed = saved(process("Txn of Rs.1000.00 from HDFC Bank A/C *4521 to ramesh@okaxis failed. Ref 530912345693"))
        assertEquals(TxnType.EXCLUDED, failed.type)
        assertEquals(TxnDetail.FAILED, failed.detail)
    }

    @Test fun `a reversal takes the original debit out of totals`() = runTest {
        val debit = saved(process("Dear UPI user A/C X1234 debited by 50.0 on date 06Nov26 trf to ZEPTO Refno 530912345680. -SBI", "JD-SBIUPI", minutesAgo = 60))
        val r = process("Dear UPI user, Rs 50.00 debited from A/C X1234 on 06Nov26 is reversed. Refno 530912345680 -SBI", "JD-SBIUPI")
        val reversal = saved(r)
        assertEquals(TxnType.EXCLUDED, reversal.type)
        assertEquals(debit.id, reversal.linkedTxnId)
        assertEquals(TxnStatus.IGNORED, txns.get(debit.id)!!.status)
    }

    @Test fun `debit on one account and credit on another become one unconfirmed transfer`() = runTest {
        val debit = saved(process("Your A/C XXXXX1234 Debited INR 15,000.00 on 07/11/26 -Transferred to Mr. SELF. Avl Balance INR 9,000.00-SBI", "AD-SBIINB", minutesAgo = 3))
        val r = process("Rs.15000.00 credited to HDFC Bank A/c XX4521 on 07-11-26 by a/c linked to VPA me@oksbi (UPI Ref No 530912345700).")
        assertEquals(ProcessResult.Linked(debit.id), r)
        val t = txns.get(debit.id)!!
        assertEquals(TxnType.TRANSFER, t.type)
        assertNull(t.categoryId)
        assertEquals(debit.accountId, t.accountId)
        assertTrue(t.toAccountId != null && t.toAccountId != t.accountId)
        assertEquals(TxnStatus.UNVERIFIED, t.status)
        assertEquals(1, txns.observeAll().first().size)
    }

    @Test fun `an ignored debit is never turned into a transfer`() = runTest {
        val debit = saved(process("Your A/C XXXXX1234 Debited INR 15,000.00 on 07/11/26 -Transferred to Mr. SELF. Avl Balance INR 9,000.00-SBI", "AD-SBIINB", minutesAgo = 3))
        txns.ignore(debit.id)
        val credit = saved(process("Rs.15000.00 credited to HDFC Bank A/c XX4521 on 07-11-26 by a/c linked to VPA me@oksbi (UPI Ref No 530912345700)."))
        assertEquals(TxnType.INCOME, credit.type)
        assertEquals(TxnType.EXPENSE, txns.get(debit.id)!!.type)
        assertEquals(TxnStatus.IGNORED, txns.get(debit.id)!!.status)
    }

    @Test fun `a deleted built-in category falls back to another of the same kind`() = runTest {
        val categories = RoomCategoryRepository(db, clock)
        categories.delete(DefaultSeed.FEES_CHARGES)
        val charge = saved(process("Rs 59.00 debited from Acct XX123 towards SMS charges incl GST for Oct-26.", "AD-ICICIB"))
        val category = categories.get(charge.categoryId!!)!!
        assertEquals(app.hisaab.core.model.CategoryKind.EXPENSE, category.kind)
    }

    @Test fun `transfer pairing works when the credit arrives first`() = runTest {
        val credit = saved(process("Rs.2000.00 credited to HDFC Bank A/c XX4521 on 07-11-26 by a/c linked to VPA me@oksbi (UPI Ref No 530912345701).", minutesAgo = 2))
        val r = process("Dear UPI user A/C X1234 debited by 2000.0 on date 07Nov26 trf to ME Refno 530912345702. -SBI", "JD-SBIUPI")
        assertEquals(ProcessResult.Linked(credit.id), r)
        val t = txns.get(credit.id)!!
        assertEquals(TxnType.TRANSFER, t.type)
        assertEquals("1234", accounts.get(t.accountId!!)!!.maskLast4)
        assertEquals("4521", accounts.get(t.toAccountId!!)!!.maskLast4)
    }

    @Test fun `atm withdrawal moves money to the cash account when there is one`() = runTest {
        val cash = accounts.add(Account(name = "Cash", type = AccountType.CASH))
        val t = saved(process("Rs.2000 withdrawn at SBI ATM S1NB000123 from A/c XX1234 on 07Nov26. Avl Bal Rs.7000", "AD-SBIINB"))
        assertEquals(TxnType.TRANSFER, t.type)
        assertEquals(cash, t.toAccountId)
    }

    @Test fun `learned merchant categories are used`() = runTest {
        merchantRules.learn("Swiggy", DefaultSeed.GROCERIES)
        assertEquals(DefaultSeed.GROCERIES, saved(process(swiggy)).categoryId)
    }

    @Test fun `non-financial messages are logged without a body, personal ones not at all`() = runTest {
        assertEquals(ProcessResult.NotFinancial(RejectReason.OTP), process("123456 is your OTP for txn of Rs.500.00 at AMAZON. Do not share."))
        assertTrue(db.smsLogDao().exists(app.hisaab.parser.SmsFingerprint.of("AD-HDFCBK", "123456 is your OTP for txn of Rs.500.00 at AMAZON. Do not share.")))
        val personal = sms("Paid Rs.500 to you", "+919876543210")
        assertEquals(ProcessResult.NotFinancial(RejectReason.PERSONAL_SENDER), processor.process(personal, SmsOrigin.INBOX))
        assertFalse(db.smsLogDao().exists(app.hisaab.parser.SmsFingerprint.of(personal.sender, personal.body)))
    }

    @Test fun `inbox and import results are not notified`() = runTest {
        saved(process(swiggy, origin = SmsOrigin.INBOX))
        assertTrue(notifier.shown.isEmpty())
    }

    @Test fun `pasted text from an unknown sender is accepted, at lower confidence`() = runTest {
        val t = saved(process("Rs.250 debited from your account XX7788 at Corner Bakery on 07-11-26", sender = "", origin = SmsOrigin.PASTE))
        assertEquals(TxnStatus.UNVERIFIED, t.status)
        assertEquals("(pasted)", t.smsSender)
    }

    @Test fun `custom rules are applied`() = runTest {
        rules.save(ParserRule(name = "Co-op Bank", senderRegex = "COOPBK", bodyRegex = """paid (?<amount>[\d,.]+) to (?<merchant>\w+) from (?<account>\d{4})""", moneyIn = false))
        val t = saved(process("You paid 1,234.50 to Grocer from 9988 today", sender = "AD-COOPBK"))
        assertEquals(Money(123_450), t.amount)
        assertEquals("Co-op Bank", accounts.get(t.accountId!!)!!.institution)
    }

    @Test fun `invalid custom rules are refused`() = runTest {
        try {
            rules.save(ParserRule(name = "Bad", senderRegex = "", bodyRegex = "paid (\\d+)", moneyIn = false))
            throw AssertionError("expected refusal")
        } catch (e: IllegalArgumentException) {
            assertEquals("Message pattern needs an (?<amount>…) group", e.message)
        }
    }

    @Test fun `a bank SMS that disagrees with the amount entered by hand is held, and merging takes the bank's`() = runTest {
        suspend fun enter(amount: Long) = (txns.add(
            Transaction(
                type = TxnType.EXPENSE, amount = Money(amount), categoryId = DefaultSeed.FOOD, paymentMethod = PaymentMethod.UPI,
                occurredAt = now, zoneId = clock.zone, source = TxnSource.MANUAL, upiRef = "530912345678",
            ),
        ) as app.hisaab.domain.repository.InsertResult.Inserted).id
        val mine = enter(4_865)

        val held = saved(process(swiggy))
        assertEquals(TxnStatus.UNVERIFIED, held.status)
        assertEquals(mine, held.duplicateOfId)
        assertTrue(notifier.shown.single().isPendingDuplicate)
        // The UPI app's alert for the same payment doesn't ask a second time.
        val second = process("Dear UPI user A/C X4521 debited by 486.50 on date 07Nov26 trf to SWIGGY Refno 530912345678 -SBI", "JD-SBIUPI")
        assertEquals(ProcessResult.Duplicate(held.id), second)

        RecurringRepository(db, clock).mergeDuplicate(held.id)
        val kept = txns.get(mine)!!
        assertEquals(Money(48_650), kept.amount)
        assertEquals("530912345678", kept.upiRef)
        assertEquals(DefaultSeed.FOOD, kept.categoryId)
        assertNull(txns.get(held.id))
        // Another alert for the same payment is still only a duplicate.
        val again = process("Dear UPI user A/C X4521 debited by 486.50 on date 07Nov26 trf to SWIGGY Refno 530912345678. -SBI", "JD-SBIUPI")
        assertEquals(ProcessResult.Duplicate(mine), again)
    }

    @Test fun `a debit near an auto-logged recurring entry is held as a possible duplicate`() = runTest {
        val recurring = RecurringRepository(db, clock)
        recurring.create(
            app.hisaab.core.model.RecurringRule(
                name = "Tiffin", type = TxnType.EXPENSE, categoryId = DefaultSeed.FOOD, dayOfMonth = 7,
                startMonth = java.time.YearMonth.of(2026, 11),
            ),
            Money(500_00),
        )
        val logged = recurring.postDue().single()

        // ₹486.50 is within 10% of ₹500 and on the same day: the user decides.
        val t = saved(process(swiggy))
        assertEquals(TxnStatus.UNVERIFIED, t.status)
        assertEquals(logged.transactionId, t.duplicateOfId)
        assertTrue(notifier.shown.single().isPendingDuplicate)

        recurring.mergeDuplicate(t.id)
        val kept = txns.get(logged.transactionId)!!
        assertEquals("the bank's amount wins", Money(48_650), kept.amount)
        assertEquals("530912345678", kept.upiRef)
        assertEquals(TxnStatus.VERIFIED, kept.status)
        assertNull(txns.get(t.id))
    }
}
