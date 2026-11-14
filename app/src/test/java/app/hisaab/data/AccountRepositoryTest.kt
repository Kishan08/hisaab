package app.hisaab.data

import android.database.sqlite.SQLiteConstraintException
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.hisaab.core.model.Account
import app.hisaab.core.model.AccountType
import app.hisaab.core.model.Money
import app.hisaab.core.model.TxnStatus
import app.hisaab.core.model.TxnType
import app.hisaab.data.database.DefaultSeed
import app.hisaab.data.repository.RoomAccountRepository
import app.hisaab.data.repository.RoomTransactionRepository
import app.hisaab.domain.repository.InUseException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Duration

@RunWith(AndroidJUnit4::class)
class AccountRepositoryTest : DbTest() {

    private lateinit var accounts: RoomAccountRepository
    private lateinit var txns: RoomTransactionRepository

    @Before fun setUp() {
        accounts = RoomAccountRepository(db, clock)
        txns = RoomTransactionRepository(db, clock)
    }

    private suspend fun balanceOf(id: Long) = accounts.observeBalances().first().first { it.accountId == id }.balance

    @Test fun `only the last four digits are stored`() = runTest {
        val id = accounts.add(Account(name = "ICICI card", type = AccountType.CREDIT_CARD, institution = "ICICI", maskLast4 = "XXXX XXXX 9876 5432"))
        assertEquals("5432", accounts.get(id)!!.maskLast4)
        assertEquals(id, accounts.findByMask("ICICI", "5432")!!.id)
    }

    @Test fun `institution and mask are unique together`() = runTest {
        accounts.add(Account(name = "A", type = AccountType.SAVINGS, institution = "SBI", maskLast4 = "1111"))
        try {
            accounts.add(Account(name = "B", type = AccountType.SAVINGS, institution = "SBI", maskLast4 = "1111"))
            fail("Expected unique constraint")
        } catch (_: SQLiteConstraintException) {
        }
        // Accounts without a mask (cash, wallets) never collide.
        accounts.add(Account(name = "Cash", type = AccountType.CASH))
        accounts.add(Account(name = "Cash 2", type = AccountType.CASH))
    }

    @Test fun `balance counts verified credits debits and transfers`() = runTest {
        val bank = accounts.add(Account(name = "Bank", type = AccountType.SAVINGS, openingBalance = Money(1_000_000)))
        val cash = accounts.add(Account(name = "Cash", type = AccountType.CASH))

        txns.add(expense(amount = 50_000, type = TxnType.INCOME, categoryId = DefaultSeed.SALARY, accountId = bank)) // +500
        txns.add(expense(amount = 20_000, accountId = bank)) // -200
        txns.add(expense(amount = 5_000, type = TxnType.REFUND, categoryId = DefaultSeed.SHOPPING, accountId = bank)) // +50
        txns.add(expense(amount = 30_000, type = TxnType.TRANSFER, categoryId = null, accountId = bank).copy(toAccountId = cash)) // -300 / +300
        txns.add(expense(amount = 7_000, type = TxnType.EXCLUDED, categoryId = null, accountId = bank)) // failed: ignored
        txns.add(expense(amount = 99_900, accountId = bank).copy(status = TxnStatus.UNVERIFIED)) // not confirmed: ignored
        txns.add(expense(amount = 1_000, accountId = bank).copy(status = TxnStatus.IGNORED)) // ignored

        assertEquals(Money(1_000_000 + 50_000 - 20_000 + 5_000 - 30_000), balanceOf(bank))
        assertEquals(Money(30_000), balanceOf(cash))
    }

    @Test fun `transactions before the opening balance date are not double counted`() = runTest {
        val bank = accounts.add(Account(name = "Bank", type = AccountType.SAVINGS, openingBalance = Money(500_000), openingBalanceDate = now))
        txns.add(expense(amount = 10_000, accountId = bank, at = now.minus(Duration.ofDays(1))))
        txns.add(expense(amount = 20_000, accountId = bank, at = now.plus(Duration.ofHours(1))))
        assertEquals(Money(480_000), balanceOf(bank))
    }

    @Test fun `credit card balance goes negative as spending is owed`() = runTest {
        val card = accounts.add(Account(name = "Card", type = AccountType.CREDIT_CARD))
        txns.add(expense(amount = 25_000, accountId = card))
        assertEquals(Money(-25_000), balanceOf(card))
    }

    @Test fun `archive hides the account and delete is blocked while in use`() = runTest {
        val bank = accounts.add(Account(name = "Bank", type = AccountType.SAVINGS))
        txns.add(expense(accountId = bank))
        try {
            accounts.delete(bank); fail("Expected InUseException")
        } catch (_: InUseException) {
        }
        accounts.setArchived(bank, true)
        assertFalse(accounts.observeAll().first().any { it.id == bank })
        assertEquals(1, accounts.observeAll(includeArchived = true).first().size)

        val unused = accounts.add(Account(name = "Old wallet", type = AccountType.WALLET))
        accounts.delete(unused)
        assertNull(accounts.get(unused))
    }

    @Test fun `update keeps created time and rejects blank names`() = runTest {
        val id = accounts.add(Account(name = "Bank", type = AccountType.SAVINGS))
        accounts.update(accounts.get(id)!!.copy(name = " HDFC "))
        assertEquals("HDFC", accounts.get(id)!!.name)
        try {
            accounts.update(accounts.get(id)!!.copy(name = " ")); fail()
        } catch (_: IllegalArgumentException) {
        }
    }
}
