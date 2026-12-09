package app.hisaab.data.backup

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.hisaab.core.model.Category
import app.hisaab.core.model.CategoryKind
import app.hisaab.core.model.Money
import app.hisaab.core.model.RecurringRule
import app.hisaab.core.model.TxnType
import app.hisaab.data.DbTest
import app.hisaab.data.database.DefaultSeed
import app.hisaab.data.database.HisaabDatabase
import app.hisaab.data.database.SeedCallback
import app.hisaab.data.preferences.UserPreferencesRepository
import app.hisaab.data.repository.RecurringRepository
import app.hisaab.data.repository.RoomCategoryRepository
import app.hisaab.data.repository.RoomTransactionRepository
import app.hisaab.testing.InMemoryDataStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.YearMonth

/** Recurring rules and the investment flag in backups (clock fixed at 7 Nov 2026, 12:00 IST). */
@RunWith(AndroidJUnit4::class)
class RecurringBackupTest : DbTest() {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val oct = YearMonth.of(2026, 10)
    private val nov = YearMonth.of(2026, 11)

    private fun freshDb(): HisaabDatabase =
        Room.inMemoryDatabaseBuilder(context, HisaabDatabase::class.java).addCallback(SeedCallback(clock)).allowMainThreadQueries().build()

    private fun prefs() = UserPreferencesRepository(InMemoryDataStore())

    /** An EMI logged for October and November, with a new amount from December, and a user investment category. */
    private suspend fun seed(): Long {
        val repo = RecurringRepository(db, clock)
        val id = repo.create(
            RecurringRule(name = "Home loan EMI", type = TxnType.EXPENSE, categoryId = DefaultSeed.EMI_LOANS, dayOfMonth = 5, startMonth = oct),
            Money(25_000_00),
        )
        repo.postDue()
        repo.changeAmount(id, Money(27_000_00), includeThisMonth = false)
        RoomCategoryRepository(db, clock).add(
            Category(name = "Chit fund", kind = CategoryKind.EXPENSE, icon = "savings", color = "GREEN", isInvestment = true),
        )
        return id
    }

    @Test fun `fresh installs have the built-in Investments flagged`() = runBlocking {
        assertTrue(db.categoryDao().getById(DefaultSeed.INVESTMENTS)!!.isInvestment)
    }

    @Test fun `rules, amounts, logged links and the investment flag restore, and nothing is logged twice`() = runBlocking {
        seed()
        val backup = BackupManager(db, prefs(), clock).create()
        assertEquals(Backup.VERSION, backup.version)
        assertEquals(mapOf("2026-10" to 25_000_00L, "2026-12" to 27_000_00L), backup.recurring.single().amounts)

        val target = freshDb()
        try {
            BackupManager(target, prefs(), clock).restore(BackupCodec.decode(BackupCodec.encode(backup, null), null))
            val repo = RecurringRepository(target, clock)
            val rule = repo.observeRules().first().single()
            assertEquals(nov, rule.postedThrough)
            assertEquals(Money(27_000_00), rule.amountFor(YearMonth.of(2027, 1)))
            val logged = RoomTransactionRepository(target, clock).observeAll().first()
            assertEquals(setOf(oct, nov), logged.mapNotNull { it.recurringMonth }.toSet())
            assertTrue(logged.all { it.recurringRuleId == rule.id })
            assertTrue("already logged on the old phone", repo.postDue().isEmpty())
            assertTrue(target.categoryDao().observeAll().first().single { it.name == "Chit fund" }.isInvestment)

            // Restoring again matches the rule by name and skips the transactions.
            val again = BackupManager(target, prefs(), clock).restore(backup)
            assertEquals(0, again.transactionsAdded)
            assertEquals(1, repo.observeRules().first().size)
        } finally {
            target.close()
        }
    }

    @Test fun `a transaction pointing to a missing recurring rule is rejected`() = runBlocking {
        seed()
        val backup = BackupManager(db, prefs(), clock).create()
        val broken = backup.copy(recurring = emptyList())
        assertThrows(BackupException::class.java) { BackupValidator.validate(broken) }
        val badAmount = backup.copy(recurring = backup.recurring.map { it.copy(amounts = mapOf("2026-10" to 0L)) })
        assertThrows(BackupException::class.java) { BackupValidator.validate(badAmount) }
        Unit
    }
}
