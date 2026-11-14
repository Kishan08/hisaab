package app.hisaab.core.model

import app.hisaab.core.model.TxnValidationError.AMOUNT_NOT_POSITIVE
import app.hisaab.core.model.TxnValidationError.CATEGORY_REQUIRED
import app.hisaab.core.model.TxnValidationError.CONFIDENCE_OUT_OF_RANGE
import app.hisaab.core.model.TxnValidationError.TO_ACCOUNT_ONLY_FOR_TRANSFER
import app.hisaab.core.model.TxnValidationError.TRANSFER_HAS_CATEGORY
import app.hisaab.core.model.TxnValidationError.TRANSFER_NEEDS_TWO_ACCOUNTS
import app.hisaab.core.model.TxnValidationError.TRANSFER_SAME_ACCOUNT
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId

class TransactionValidationTest {

    private val ist = ZoneId.of("Asia/Kolkata")

    private fun txn(type: TxnType = TxnType.EXPENSE, amount: Long = 100, categoryId: Long? = 1, from: Long? = null, to: Long? = null, confidence: Int? = null) =
        Transaction(
            type = type,
            amount = Money(amount),
            categoryId = categoryId,
            accountId = from,
            toAccountId = to,
            occurredAt = Instant.parse("2026-10-31T20:00:00Z"),
            zoneId = ist,
            confidence = confidence,
        )

    @Test fun `valid expense has no errors`() = assertTrue(txn().validate().isEmpty())

    @Test fun `amount must be positive`() {
        assertEquals(listOf(AMOUNT_NOT_POSITIVE), txn(amount = 0).validate())
        assertEquals(listOf(AMOUNT_NOT_POSITIVE), txn(amount = -5).validate())
    }

    @Test fun `expense income and refund need a category`() {
        listOf(TxnType.EXPENSE, TxnType.INCOME, TxnType.REFUND).forEach {
            assertEquals(listOf(CATEGORY_REQUIRED), txn(type = it, categoryId = null).validate())
        }
    }

    @Test fun `transfer rules`() {
        assertTrue(txn(TxnType.TRANSFER, categoryId = null, from = 1, to = 2).validate().isEmpty())
        assertEquals(listOf(TRANSFER_NEEDS_TWO_ACCOUNTS), txn(TxnType.TRANSFER, categoryId = null, from = 1).validate())
        assertEquals(listOf(TRANSFER_SAME_ACCOUNT), txn(TxnType.TRANSFER, categoryId = null, from = 1, to = 1).validate())
        assertEquals(listOf(TRANSFER_HAS_CATEGORY), txn(TxnType.TRANSFER, categoryId = 3, from = 1, to = 2).validate())
    }

    @Test fun `only transfers have a destination account`() {
        assertEquals(listOf(TO_ACCOUNT_ONLY_FOR_TRANSFER), txn(from = 1, to = 2).validate())
        assertEquals(listOf(TO_ACCOUNT_ONLY_FOR_TRANSFER), txn(TxnType.EXCLUDED, categoryId = null, to = 2).validate())
    }

    @Test fun `excluded may have no category`() = assertTrue(txn(TxnType.EXCLUDED, categoryId = null).validate().isEmpty())

    @Test fun `confidence range`() {
        assertEquals(listOf(CONFIDENCE_OUT_OF_RANGE), txn(confidence = 101).validate())
        assertTrue(txn(confidence = 0).validate().isEmpty())
    }

    @Test fun `attributed month uses the transaction's zone, not UTC`() {
        // 20:00 UTC on 31 Oct is 01:30 on 1 Nov in India.
        assertEquals(YearMonth.of(2026, 11), txn().attributedMonth)
    }
}
