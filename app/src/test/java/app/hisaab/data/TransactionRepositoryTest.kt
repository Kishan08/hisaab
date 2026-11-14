package app.hisaab.data

import android.database.sqlite.SQLiteConstraintException
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.hisaab.core.model.Account
import app.hisaab.core.model.AccountType
import app.hisaab.core.model.InvalidTransactionException
import app.hisaab.core.model.Money
import app.hisaab.core.model.TxnSource
import app.hisaab.core.model.TxnStatus
import app.hisaab.core.model.TxnType
import app.hisaab.core.model.TxnValidationError
import app.hisaab.data.database.DefaultSeed
import app.hisaab.data.database.toEntity
import app.hisaab.data.repository.RoomAccountRepository
import app.hisaab.data.repository.RoomTransactionRepository
import app.hisaab.domain.repository.DuplicateReason
import app.hisaab.domain.repository.InsertResult
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Duration
import java.time.Instant

@RunWith(AndroidJUnit4::class)
class TransactionRepositoryTest : DbTest() {

    private lateinit var repo: RoomTransactionRepository
    private var hdfc = 0L

    @Before fun setUp() = runTest {
        repo = RoomTransactionRepository(db, clock)
        hdfc = RoomAccountRepository(db, clock).add(
            Account(name = "HDFC Savings", type = AccountType.SAVINGS, institution = "HDFC Bank", maskLast4 = "4521"),
        )
    }

    private fun sms(amount: Long = 48_600, minutesFromNow: Long = 0, upi: String? = null, bank: String? = null, fp: String? = null) =
        expense(amount = amount, at = now.plus(Duration.ofMinutes(minutesFromNow)), accountId = hdfc).copy(
            source = TxnSource.SMS,
            status = TxnStatus.UNVERIFIED,
            upiRef = upi,
            bankRef = bank,
            smsFingerprint = fp,
            smsSender = "AD-HDFCBK",
        )

    private fun InsertResult.id() = when (this) {
        is InsertResult.Inserted -> id
        is InsertResult.PossibleDuplicate -> id
        is InsertResult.Duplicate -> error("unexpected duplicate")
    }

    // --- CRUD ---

    @Test fun `add get update delete`() = runTest {
        val id = repo.add(expense()).id()
        val saved = repo.get(id)!!
        assertEquals(Money(48_600), saved.amount)
        assertEquals(now, saved.createdAt)
        assertEquals("2026-11", saved.attributedMonth.toString())

        repo.update(saved.copy(amount = Money(50_000), notes = "  dinner "))
        val updated = repo.get(id)!!
        assertEquals(Money(50_000), updated.amount)
        assertEquals("dinner", updated.notes)
        assertEquals(now, updated.createdAt)

        repo.delete(id)
        assertNull(repo.get(id))
    }

    @Test fun `recent and range queries are newest first`() = runTest {
        val a = repo.add(expense(at = now.minus(Duration.ofDays(2)))).id()
        val b = repo.add(expense(at = now)).id()
        val c = repo.add(expense(at = now.minus(Duration.ofDays(40)))).id()
        assertEquals(listOf(b, a, c), repo.observeRecent(10).first().map { it.id })
        val range = repo.observeBetween(now.minus(Duration.ofDays(7)), now.plusMillis(1)).first()
        assertEquals(listOf(b, a), range.map { it.id })
    }

    // --- validation ---

    @Test fun `invalid transactions are rejected with reasons`() = runTest {
        assertErrors(listOf(TxnValidationError.AMOUNT_NOT_POSITIVE)) { repo.add(expense(amount = 0)) }
        assertErrors(listOf(TxnValidationError.CATEGORY_NOT_FOUND)) { repo.add(expense(categoryId = 9_999)) }
        assertErrors(listOf(TxnValidationError.CATEGORY_KIND_MISMATCH)) { repo.add(expense(categoryId = DefaultSeed.SALARY)) }
        assertErrors(listOf(TxnValidationError.CATEGORY_KIND_MISMATCH)) {
            repo.add(expense(type = TxnType.INCOME, categoryId = DefaultSeed.FOOD))
        }
        assertTrue(repo.observeRecent(10).first().isEmpty())
    }

    @Test fun `refund uses an expense category, income uses an income category`() = runTest {
        repo.add(expense(type = TxnType.REFUND, categoryId = DefaultSeed.SHOPPING)).id()
        repo.add(expense(type = TxnType.INCOME, categoryId = DefaultSeed.SALARY)).id()
    }

    private suspend fun assertErrors(expected: List<TxnValidationError>, block: suspend () -> Unit) {
        try {
            block()
            fail("Expected InvalidTransactionException")
        } catch (e: InvalidTransactionException) {
            assertEquals(expected, e.errors)
        }
    }

    // --- dedupe ---

    @Test fun `same UPI ref and type is a duplicate`() = runTest {
        val first = repo.add(sms(upi = "530912345678")).id()
        val second = repo.add(sms(upi = "530912345678", minutesFromNow = 30, fp = "other"))
        assertEquals(InsertResult.Duplicate(first, DuplicateReason.UPI_REF), second)
        assertEquals(1, repo.observeRecent(10).first().size)
    }

    @Test fun `reversal may share the UPI ref of the original debit`() = runTest {
        repo.add(sms(upi = "530912345678")).id()
        val reversal = sms(upi = "530912345678").copy(type = TxnType.EXCLUDED, categoryId = null)
        assertTrue(repo.add(reversal) is InsertResult.Inserted)
    }

    @Test fun `same bank ref on the same account is a duplicate`() = runTest {
        val first = repo.add(sms(bank = "N123456789")).id()
        assertEquals(InsertResult.Duplicate(first, DuplicateReason.BANK_REF), repo.add(sms(bank = "N123456789", minutesFromNow = 60)))
    }

    @Test fun `same SMS fingerprint is a duplicate`() = runTest {
        val first = repo.add(sms(fp = "abc")).id()
        assertEquals(InsertResult.Duplicate(first, DuplicateReason.SMS_FINGERPRINT), repo.add(sms(fp = "abc", minutesFromNow = 90)))
    }

    @Test fun `similar SMS within two minutes is kept but flagged unverified`() = runTest {
        val first = repo.add(sms(fp = "a")).id()
        repo.confirm(first)
        val result = repo.add(sms(fp = "b", minutesFromNow = 1).copy(status = TxnStatus.VERIFIED))
        assertTrue(result is InsertResult.PossibleDuplicate)
        result as InsertResult.PossibleDuplicate
        assertEquals(first, result.similarToId)
        assertEquals(TxnStatus.UNVERIFIED, repo.get(result.id)!!.status)
        assertEquals(2, repo.observeRecent(10).first().size)
    }

    @Test fun `identical amounts at different times are never duplicates`() = runTest {
        repo.add(sms(fp = "a")).id()
        assertTrue(repo.add(sms(fp = "b", minutesFromNow = 3)) is InsertResult.Inserted)
        assertTrue(repo.add(expense()) is InsertResult.Inserted)
        assertTrue(repo.add(expense()) is InsertResult.Inserted) // two manual ₹486 entries at the same time are fine
    }

    @Test fun `unique indexes back up the dedupe lookups`() = runTest {
        val dao = db.transactionDao()
        dao.insert(sms(fp = "same").toEntity())
        try {
            dao.insert(sms(fp = "same", minutesFromNow = 5).toEntity())
            fail("Expected unique constraint on sms_fingerprint")
        } catch (_: SQLiteConstraintException) {
        }
    }

    // --- review queue ---

    @Test fun `unverified queue count confirm ignore`() = runTest {
        val a = repo.add(sms(fp = "a")).id()
        val b = repo.add(sms(fp = "b", amount = 1_000)).id()
        assertEquals(2, repo.observeUnverifiedCount().first())
        repo.confirm(a)
        repo.ignore(b)
        assertEquals(0, repo.observeUnverifiedCount().first())
        assertEquals(TxnStatus.VERIFIED, repo.get(a)!!.status)
        assertEquals(TxnStatus.IGNORED, repo.get(b)!!.status)
    }

    @Test fun `deleting a purchase unlinks its refund`() = runTest {
        val purchase = repo.add(expense(categoryId = DefaultSeed.SHOPPING)).id()
        val refund = repo.add(expense(type = TxnType.REFUND, categoryId = DefaultSeed.SHOPPING).copy(linkedTxnId = purchase)).id()
        repo.delete(purchase)
        assertNull(repo.get(refund)!!.linkedTxnId)
    }

    @Test fun `month view follows the attributed month`() = runTest {
        val oct31 = Instant.parse("2026-10-31T10:00:00Z")
        val salary = expense(type = TxnType.INCOME, categoryId = DefaultSeed.SALARY, at = oct31)
            .copy(attributedMonth = java.time.YearMonth.of(2026, 11))
        val octSpend = expense(at = oct31)
        val novSpend = expense()
        val ids = listOf(salary, octSpend, novSpend).map { repo.add(it).id() }
        assertEquals(listOf(ids[2], ids[0]), repo.observeMonth(java.time.YearMonth.of(2026, 11)).first().map { it.id })
        assertEquals(listOf(ids[1]), repo.observeMonth(java.time.YearMonth.of(2026, 10)).first().map { it.id })
        assertEquals(3, repo.observeAll().first().size)
    }
}
