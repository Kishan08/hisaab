package app.hisaab.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.hisaab.core.model.Money
import app.hisaab.core.model.TxnStatus
import app.hisaab.data.backup.Backup
import app.hisaab.data.backup.BackupBudget
import app.hisaab.data.backup.BackupCodec
import app.hisaab.data.backup.BackupException
import app.hisaab.data.backup.BackupManager
import app.hisaab.data.database.DefaultSeed
import app.hisaab.data.database.HisaabDatabase
import app.hisaab.data.database.SeedCallback
import app.hisaab.data.preferences.UserPreferencesRepository
import app.hisaab.data.repository.BudgetRepository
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
import java.time.Clock
import java.time.Instant

/** Storing, announcing and backing up budgets (clock fixed at 7 Nov 2026). */
@RunWith(AndroidJUnit4::class)
class BudgetTest : DbTest() {
    private val repo by lazy { BudgetRepository(db) }
    private val txns by lazy { RoomTransactionRepository(db, clock) }
    private val prefs = UserPreferencesRepository(InMemoryDataStore())
    private val announced = mutableListOf<String>()
    private val alerts by lazy { alertsAt(clock) }

    private fun alertsAt(clock: Clock) = budgetAlerts(prefs, clock) { s, name -> announced += "${name ?: "All"} ${s.pct}" }

    private suspend fun spend(rupees: Long, at: Instant = now) = txns.add(expense(amount = rupees * 100, at = at))

    @Test fun `one budget per category and one overall, removed with the category`() = runBlocking {
        repo.set(null, Money(10_000_00))
        repo.set(null, Money(12_000_00))
        repo.set(DefaultSeed.PETS, Money(500_00))
        assertEquals(listOf(null to 12_000_00L, DefaultSeed.PETS to 500_00L), repo.observeAll().first().map { it.categoryId to it.limit.minor })
        RoomCategoryRepository(db, clock).delete(DefaultSeed.PETS)
        assertEquals(listOf<Long?>(null), repo.observeAll().first().map { it.categoryId })
        assertThrows(IllegalArgumentException::class.java) { runBlocking { repo.set(null, Money.ZERO) } }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { repo.set(DefaultSeed.SALARY, Money(1_00)) } }
        Unit
    }

    @Test fun `each level is announced once a month`() = runBlocking {
        repo.set(DefaultSeed.FOOD, Money(1_000_00))
        spend(700)
        alerts.check()
        assertEquals(emptyList<String>(), announced)
        spend(100)
        alerts.check()
        spend(50)
        alerts.check()
        assertEquals(listOf("Food 80"), announced.map { it.replace(Regex("^.* "), "Food ") })
        spend(200)
        alerts.check()
        alerts.check()
        assertEquals(2, announced.size)
        assertTrue(announced.last().endsWith(" 105"))

        // The next month starts afresh.
        val december = Instant.parse("2026-12-07T06:30:00Z")
        spend(900, december)
        alertsAt(Clock.fixed(december, zone)).check()
        assertEquals(3, announced.size)
        assertTrue(announced.last().endsWith(" 90"))
    }

    @Test fun `passing both levels at once announces only the higher, and unconfirmed spending none`() = runBlocking {
        repo.set(null, Money(1_000_00))
        txns.add(expense(amount = 5_000_00).copy(status = TxnStatus.UNVERIFIED, upiRef = "111122223333"))
        alerts.check()
        assertEquals(emptyList<String>(), announced)
        spend(1_500)
        alerts.check()
        assertEquals(listOf("All 150"), announced)
    }

    @Test fun `silent checks and the setting mark levels without announcing, and a new limit starts afresh`() = runBlocking {
        repo.set(null, Money(1_000_00))
        spend(850)
        alerts.check(notify = false)
        alerts.check()
        assertEquals(emptyList<String>(), announced)

        repo.set(null, Money(2_000_00))
        prefs.setBudgetAlerts(false)
        spend(800)
        alerts.check()
        prefs.setBudgetAlerts(true)
        alerts.check()
        assertEquals("nothing old is announced when the setting comes back on", emptyList<String>(), announced)
        spend(400)
        alerts.check()
        assertEquals(listOf("All 102"), announced)
    }

    @Test fun `budgets restore, a limit on the phone wins, and older files still restore`() = runBlocking {
        repo.set(null, Money(10_000_00))
        repo.set(DefaultSeed.FOOD, Money(3_000_00))
        prefs.setBudgetAlerts(false)
        val backup = BackupManager(db, prefs, clock).create()
        val target = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), HisaabDatabase::class.java)
            .addCallback(SeedCallback(clock)).allowMainThreadQueries().build()
        try {
            val targetPrefs = UserPreferencesRepository(InMemoryDataStore())
            val manager = BackupManager(target, targetPrefs, clock)
            BudgetRepository(target).set(null, Money(7_000_00))
            manager.restore(BackupCodec.decode(BackupCodec.encode(backup, null), null))
            manager.restore(backup)
            val restored = BudgetRepository(target).observeAll().first().map { it.categoryId to it.limit.minor }
            assertEquals(listOf(null to 7_000_00L, DefaultSeed.FOOD to 3_000_00L), restored)
            assertEquals(false, targetPrefs.general.first().budgetAlerts)
            // Version 4 has neither field: the setting on the phone stays.
            manager.restore(backup.copy(version = 4, budgets = emptyList(), preferences = backup.preferences.copy(budgetAlerts = null)))
            assertEquals(false, targetPrefs.general.first().budgetAlerts)
            fun bad(vararg b: BackupBudget): Backup = backup.copy(budgets = b.toList())
            listOf(bad(BackupBudget(null, 0)), bad(BackupBudget(987_654, 100)), bad(BackupBudget(DefaultSeed.SALARY, 100)), bad(BackupBudget(null, 1), BackupBudget(null, 2)))
                .forEach { assertThrows(BackupException::class.java) { runBlocking { manager.restore(it) } } }
        } finally {
            target.close()
        }
    }
}
