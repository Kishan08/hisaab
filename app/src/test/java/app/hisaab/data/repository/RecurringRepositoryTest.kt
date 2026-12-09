package app.hisaab.data.repository

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.hisaab.core.model.Money
import app.hisaab.core.model.RecurringRule
import app.hisaab.core.model.Transaction
import app.hisaab.core.model.TxnSource
import app.hisaab.core.model.TxnStatus
import app.hisaab.core.model.TxnType
import app.hisaab.data.DbTest
import app.hisaab.data.database.DefaultSeed
import app.hisaab.domain.repository.InsertResult
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Clock
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime

/** Recurring rules against a real in-memory database. The clock starts on 7 Nov 2026 and is moved by the tests. */
@RunWith(AndroidJUnit4::class)
class RecurringRepositoryTest : DbTest() {
    private class MovableClock(var instant: Instant, private val zone: ZoneId) : Clock() {
        override fun getZone(): ZoneId = zone
        override fun withZone(zone: ZoneId): Clock = MovableClock(instant, zone)
        override fun instant(): Instant = instant
    }

    private lateinit var time: MovableClock
    private lateinit var repo: RecurringRepository
    private lateinit var txns: RoomTransactionRepository
    private val nov = YearMonth.of(2026, 11)
    private val dec = YearMonth.of(2026, 12)

    @Before fun setUp() {
        time = MovableClock(now, zone)
        repo = RecurringRepository(db, time)
        txns = RoomTransactionRepository(db, time)
    }

    private fun moveTo(y: Int, m: Int, d: Int, h: Int = 12) {
        time.instant = ZonedDateTime.of(y, m, d, h, 0, 0, 0, zone).toInstant()
    }

    private fun emi(day: Int = 5, start: YearMonth = nov) =
        RecurringRule(name = "Home loan EMI", type = TxnType.EXPENSE, categoryId = DefaultSeed.EMI_LOANS, dayOfMonth = day, startMonth = start)

    private suspend fun all(): List<Transaction> = txns.observeAll().first()

    @Test fun `due months are logged once and confirmed`() = runBlocking {
        val id = repo.create(emi(), Money(25_000_00))
        val first = repo.postDue()
        assertEquals(1, first.size)
        assertFalse(first.single().isPossibleDuplicate)
        assertTrue("a second run logs nothing", repo.postDue().isEmpty())

        val t = all().single()
        assertEquals(TxnSource.RECURRING, t.source)
        assertEquals(TxnStatus.VERIFIED, t.status)
        assertEquals(nov, t.recurringMonth)
        assertEquals(id, t.recurringRuleId)
        assertEquals(nov, repo.get(id)!!.postedThrough)

        // Phone off for two months: both are caught up.
        moveTo(2027, 1, 20)
        assertEquals(2, repo.postDue().size)
        assertEquals(listOf(nov, dec, YearMonth.of(2027, 1)), all().mapNotNull { it.recurringMonth }.sorted())
    }

    @Test fun `a skipped month is not logged again`() = runBlocking {
        repo.create(emi(), Money(25_000_00))
        val logged = repo.postDue().single()
        repo.skip(logged.transactionId)
        assertTrue(repo.postDue().isEmpty())
        assertTrue(all().isEmpty())
    }

    @Test fun `changing the amount never touches past months, and this month only when asked`() = runBlocking {
        val id = repo.create(emi(start = YearMonth.of(2026, 10)), Money(25_000_00))
        repo.postDue() // October and November
        assertNotNull(repo.loggedThisMonth(id))

        repo.changeAmount(id, Money(27_000_00), includeThisMonth = false)
        assertEquals(listOf(25_000_00L, 25_000_00L), all().map { it.amount.minor })
        moveTo(2026, 12, 6)
        repo.postDue()
        assertEquals(27_000_00L, all().first { it.recurringMonth == dec }.amount.minor)

        repo.changeAmount(id, Money(30_000_00), includeThisMonth = true)
        val byMonth = all().associate { it.recurringMonth to it.amount.minor }
        assertEquals(25_000_00L, byMonth[YearMonth.of(2026, 10)])
        assertEquals(25_000_00L, byMonth[nov])
        assertEquals(30_000_00L, byMonth[dec])
        assertEquals(Money(30_000_00), repo.get(id)!!.amountFor(YearMonth.of(2027, 5)))
    }

    @Test fun `a bank SMS repeating a logged entry is held, and merging keeps one row with the bank details`() = runBlocking {
        repo.create(emi(), Money(25_000_00))
        val loggedId = repo.postDue().single().transactionId

        val sms = expense(amount = 25_000_00, at = ZonedDateTime.of(2026, 11, 6, 10, 0, 0, 0, zone).toInstant(), categoryId = DefaultSeed.OTHER_EXPENSE)
            .copy(source = TxnSource.SMS, bankRef = "N123", smsSender = "HDFCBK")
        val twin = repo.loggedTwinOf(sms)
        assertEquals(loggedId, twin)
        val smsId = (txns.add(sms.copy(status = TxnStatus.UNVERIFIED, duplicateOfId = twin)) as InsertResult.Inserted).id
        assertTrue(txns.get(smsId)!!.isPendingDuplicate)
        assertNull("already paired", repo.loggedTwinOf(sms.copy(bankRef = "N999")))

        repo.mergeDuplicate(smsId)
        val kept = all().single()
        assertEquals(loggedId, kept.id)
        assertEquals("N123", kept.bankRef)
        assertEquals(TxnStatus.VERIFIED, kept.status)
        assertEquals(DefaultSeed.EMI_LOANS, kept.categoryId)
        assertEquals(nov, kept.recurringMonth)
    }

    @Test fun `an SMS that came first holds the logged entry, and keep both confirms it`() = runBlocking {
        val smsId = (txns.add(
            expense(amount = 25_000_00, at = ZonedDateTime.of(2026, 11, 4, 18, 0, 0, 0, zone).toInstant()).copy(source = TxnSource.SMS),
        ) as InsertResult.Inserted).id
        repo.create(emi(), Money(25_000_00))
        val logged = repo.postDue().single()
        assertTrue(logged.isPossibleDuplicate)
        val held = txns.get(logged.transactionId)!!
        assertEquals(smsId, held.duplicateOfId)
        assertEquals(TxnStatus.UNVERIFIED, held.status)

        repo.keepBoth(logged.transactionId)
        assertEquals(2, all().count { it.status == TxnStatus.VERIFIED })
        assertNull(txns.get(logged.transactionId)!!.duplicateOfId)
    }

    @Test fun `amounts about 10 percent off or far apart dates are not duplicates`() = runBlocking {
        repo.create(emi(), Money(25_000_00))
        val loggedId = repo.postDue().single().transactionId
        val base = expense(amount = 25_000_00).copy(source = TxnSource.SMS)
        assertEquals("salary moves a little", loggedId, repo.loggedTwinOf(base.copy(amount = Money(24_312_00))))
        assertEquals(loggedId, repo.loggedTwinOf(base.copy(amount = Money(27_500_00))))
        assertNull(repo.loggedTwinOf(base.copy(amount = Money(22_499_00))))
        assertNull(repo.loggedTwinOf(base.copy(amount = Money(28_000_00))))
        assertNull(repo.loggedTwinOf(base.copy(occurredAt = ZonedDateTime.of(2026, 11, 9, 10, 0, 0, 0, zone).toInstant())))
        assertNull(repo.loggedTwinOf(base.copy(type = TxnType.INCOME, categoryId = DefaultSeed.SALARY)))
        assertNull("manual entries aren't checked", repo.loggedTwinOf(base.copy(source = TxnSource.MANUAL, occurredAt = now)))
    }

    @Test fun `make recurring links the transaction and doesn't fill in the past`() = runBlocking {
        val oldId = (txns.add(
            expense(amount = 5_000_00, at = ZonedDateTime.of(2026, 9, 10, 10, 0, 0, 0, zone).toInstant(), categoryId = DefaultSeed.RENT),
        ) as InsertResult.Inserted).id
        val id = repo.create(emi(day = 10, start = YearMonth.of(2026, 9)).copy(name = "Rent", categoryId = DefaultSeed.RENT), Money(5_000_00), oldId)
        assertEquals(id, txns.get(oldId)!!.recurringRuleId)
        assertTrue("October counts as handled and November isn't due yet", repo.postDue().isEmpty())
        moveTo(2026, 11, 10, 10)
        assertEquals(nov, txns.get(repo.postDue().single().transactionId)!!.recurringMonth)
    }

    @Test fun `resuming a paused rule skips the months it was paused`() = runBlocking {
        val id = repo.create(emi(), Money(25_000_00))
        repo.postDue()
        repo.setPaused(id, true)
        moveTo(2027, 2, 1)
        assertTrue(repo.postDue().isEmpty())
        repo.setPaused(id, false)
        assertTrue("Dec and Jan skipped", repo.postDue().isEmpty())
        moveTo(2027, 2, 5, 10)
        assertEquals(1, repo.postDue().size)
    }

    @Test fun `deleting a rule keeps what it logged`() = runBlocking {
        val id = repo.create(emi(), Money(25_000_00))
        repo.postDue()
        repo.delete(id)
        val t = all().single()
        assertNull(t.recurringRuleId)
        assertNull(repo.nextDue(time.instant().atZone(zone)))
    }

    @Test fun `skip doesn't delete an entry that a bank SMS was merged into`() = runBlocking {
        repo.create(emi(), Money(25_000_00))
        val loggedId = repo.postDue().single().transactionId
        val smsId = (txns.add(
            expense(amount = 25_000_00, at = ZonedDateTime.of(2026, 11, 6, 10, 0, 0, 0, zone).toInstant())
                .copy(source = TxnSource.SMS, bankRef = "N1", status = TxnStatus.UNVERIFIED, duplicateOfId = loggedId),
        ) as InsertResult.Inserted).id
        assertEquals(loggedId, repo.mergeDuplicate(smsId))
        assertFalse(repo.skip(loggedId))
        assertNotNull(txns.get(loggedId))
    }

    @Test fun `after a merge the entry counts in the month of the bank's date, keeping the next-month shift`() = runBlocking {
        // EMI due on the 1st, paid on 29 Nov: it counts in November.
        moveTo(2026, 12, 1, 10)
        repo.create(emi(day = 1, start = dec), Money(10_000_00))
        val emiId = repo.postDue().single().transactionId
        val earlyId = (txns.add(
            expense(amount = 10_000_00, at = ZonedDateTime.of(2026, 11, 29, 10, 0, 0, 0, zone).toInstant())
                .copy(source = TxnSource.SMS, upiRef = "U1", status = TxnStatus.UNVERIFIED, duplicateOfId = emiId),
        ) as InsertResult.Inserted).id
        repo.mergeDuplicate(earlyId)
        assertEquals(nov, txns.get(emiId)!!.attributedMonth)

        // Salary due on the 31st, counted in the next month, credited on 30 Dec: it still counts in January.
        moveTo(2026, 12, 31, 10)
        repo.create(
            RecurringRule(name = "Salary", type = TxnType.INCOME, categoryId = DefaultSeed.SALARY, dayOfMonth = 31, countInNextMonth = true, startMonth = dec),
            Money(80_000_00),
        )
        val salaryId = repo.postDue().single().transactionId
        val creditId = (txns.add(
            expense(amount = 80_000_00, at = ZonedDateTime.of(2026, 12, 30, 10, 0, 0, 0, zone).toInstant(), categoryId = DefaultSeed.SALARY, type = TxnType.INCOME)
                .copy(source = TxnSource.SMS, bankRef = "S1", status = TxnStatus.UNVERIFIED, duplicateOfId = salaryId),
        ) as InsertResult.Inserted).id
        repo.mergeDuplicate(creditId)
        assertEquals(YearMonth.of(2027, 1), txns.get(salaryId)!!.attributedMonth)
    }

    @Test fun `next due ignores due dates already past`() = runBlocking {
        val stale = repo.create(emi(day = 1), Money(100_00)) // 1 Nov is past and, until postDue runs, not logged
        repo.create(emi(day = 20).copy(name = "SIP"), Money(500_00))
        val now = time.instant().atZone(zone)
        assertEquals(ZonedDateTime.of(2026, 11, 20, 9, 0, 0, 0, zone), repo.nextDue(after = now))
        assertNotNull(stale)
    }
}
