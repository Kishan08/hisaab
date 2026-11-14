package app.hisaab.feature.transactions.editor

import app.hisaab.core.model.Money
import app.hisaab.core.model.PaymentMethod
import app.hisaab.core.model.Transaction
import app.hisaab.core.model.TxnSource
import app.hisaab.core.model.TxnStatus
import app.hisaab.core.model.TxnType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId

class TransactionFormTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private fun form(type: TxnType = TxnType.EXPENSE) =
        TransactionForm(type = type, date = LocalDate.of(2026, 10, 31), time = LocalTime.of(21, 15))

    @Test fun `empty form reports what is missing`() {
        assertEquals(setOf(FormField.AMOUNT, FormField.CATEGORY), form().errors().keys)
        assertEquals(setOf(FormField.AMOUNT, FormField.ACCOUNT, FormField.TO_ACCOUNT), form(TxnType.TRANSFER).errors().keys)
    }

    @Test fun `amount must be a valid positive number`() {
        assertEquals("Enter a valid amount, e.g. 486.50", form().copy(amountText = "12.345").errors()[FormField.AMOUNT])
        assertEquals("Amount must be more than zero", form().copy(amountText = "0").errors()[FormField.AMOUNT])
        assertNull(form().copy(amountText = "1,200.5").errors()[FormField.AMOUNT])
    }

    @Test fun `transfer needs two different accounts`() {
        val f = form(TxnType.TRANSFER).copy(amountText = "100", accountId = 1, toAccountId = 1)
        assertEquals("Choose a different account", f.errors()[FormField.TO_ACCOUNT])
        assertTrue(f.copy(toAccountId = 2).errors().isEmpty())
    }

    @Test fun `builds a manual expense in exact paise`() {
        val t = form().copy(amountText = "1,200.50", categoryId = 1, merchant = "  Swiggy ", notes = " ", paymentMethod = PaymentMethod.UPI)
            .toTransaction(zone)
        assertEquals(Money(120_050), t.amount)
        assertEquals("Swiggy", t.merchant)
        assertNull(t.notes)
        assertEquals(TxnSource.MANUAL, t.source)
        assertEquals(TxnStatus.VERIFIED, t.status)
        assertEquals(Instant.parse("2026-10-31T15:45:00Z"), t.occurredAt)
        assertEquals(YearMonth.of(2026, 10), t.attributedMonth)
    }

    @Test fun `income can count in the next month`() {
        val f = form(TxnType.INCOME).copy(amountText = "90000", categoryId = 101, countInNextMonth = true)
        assertEquals(YearMonth.of(2026, 11), f.toTransaction(zone).attributedMonth)
        // The switch only applies to income.
        assertEquals(YearMonth.of(2026, 10), f.copy(type = TxnType.EXPENSE).attributedMonth())
    }

    @Test fun `transfer drops category and merchant`() {
        val t = form(TxnType.TRANSFER).copy(amountText = "5000", accountId = 1, toAccountId = 2, categoryId = 7, merchant = "x")
            .toTransaction(zone)
        assertNull(t.categoryId)
        assertNull(t.merchant)
        assertEquals(PaymentMethod.BANK_TRANSFER, t.paymentMethod)
    }

    @Test fun `editing keeps hidden fields and the exact original time`() {
        val original = Transaction(
            id = 42, type = TxnType.EXPENSE, amount = Money(48_637), categoryId = 1, accountId = 3,
            merchant = "Zomato", occurredAt = Instant.parse("2026-10-31T15:45:37Z"), zoneId = zone,
            source = TxnSource.SMS, status = TxnStatus.UNVERIFIED, confidence = 80,
            upiRef = "530912345678", smsFingerprint = "abc", smsSender = "AD-HDFCBK",
        )
        val f = TransactionForm.from(original)
        assertEquals("486.37", f.amountText)
        assertEquals(LocalTime.of(21, 15), f.time)

        val saved = f.copy(categoryId = 2).toTransaction(zone, original)
        assertEquals(original.copy(categoryId = 2), saved)

        // Changing the time replaces the instant.
        val moved = f.copy(time = LocalTime.of(9, 0)).toTransaction(zone, original)
        assertEquals(Instant.parse("2026-10-31T03:30:00Z"), moved.occurredAt)
    }

    @Test fun `round trip of an income counted next month`() {
        val t = form(TxnType.INCOME).copy(amountText = "90000", categoryId = 101, countInNextMonth = true).toTransaction(zone)
        assertTrue(TransactionForm.from(t).countInNextMonth)
    }
}
