package app.hisaab.feature.transactions.editor

import androidx.compose.runtime.snapshots.Snapshot
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.hisaab.core.model.Account
import app.hisaab.core.model.AccountType
import app.hisaab.core.model.Money
import app.hisaab.core.model.PaymentMethod
import app.hisaab.core.model.RuleOrigin
import app.hisaab.core.model.TxnSource
import app.hisaab.core.model.TxnStatus
import app.hisaab.core.model.TxnType
import app.hisaab.data.DbTest
import app.hisaab.data.database.DefaultSeed
import app.hisaab.data.repository.RoomAccountRepository
import app.hisaab.data.repository.RoomCategoryRepository
import app.hisaab.data.repository.RoomMerchantRuleRepository
import app.hisaab.data.repository.RoomTransactionRepository
import app.hisaab.domain.repository.InsertResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Runs the editor against a real in-memory database. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class TransactionEditorViewModelTest : DbTest() {

    private val main = UnconfinedTestDispatcher()
    private val collectors = CoroutineScope(Job() + Dispatchers.Default)
    private lateinit var txns: RoomTransactionRepository
    private lateinit var rules: RoomMerchantRuleRepository
    private lateinit var accounts: RoomAccountRepository

    @Before fun setUp() {
        Dispatchers.setMain(main)
        txns = RoomTransactionRepository(db, clock)
        rules = RoomMerchantRuleRepository(db, clock)
        accounts = RoomAccountRepository(db, clock)
    }

    @After fun tearDown() {
        collectors.cancel()
        Dispatchers.resetMain()
    }

    private fun vm(type: String = "EXPENSE", id: Long = 0, groupId: Long = 0): TransactionEditorViewModel {
        val vm = TransactionEditorViewModel(
            SavedStateHandle(mapOf("type" to type, "id" to id, "groupId" to groupId)),
            txns, RoomCategoryRepository(db, clock), accounts, rules, app.hisaab.data.repository.RoomTxnGroupRepository(db, clock), clock,
        )
        collectors.launch { vm.state.collect {} }
        waitFor {
            val e = vm.editor.value
            e.done || e.form?.let { !it.usesCategory || vm.state.value.categories.isNotEmpty() } == true
        }
        return vm
    }

    /** Waits in real time for work Room finishes on its own threads; debounce delays run on the test scheduler. */
    private fun waitFor(condition: () -> Boolean) = runBlocking {
        withTimeout(5_000) {
            while (!condition()) {
                // No composition runs in tests, so publish snapshot writes for snapshotFlow by hand.
                Snapshot.sendApplyNotifications()
                main.scheduler.advanceUntilIdle()
                delay(10)
            }
        }
    }

    private fun TransactionEditorViewModel.form() = editor.value.form!!

    @Test fun `new expense is prefilled with now and saves`() {
        val vm = vm()
        assertEquals(TxnType.EXPENSE, vm.form().type)
        assertEquals(java.time.LocalDate.of(2026, 11, 7), vm.form().date)
        assertEquals(java.time.LocalTime.of(12, 0), vm.form().time) // 06:30Z in Asia/Kolkata
        vm.setAmount("₹486.50")
        vm.setCategory(DefaultSeed.FOOD)
        vm.save()
        waitFor { vm.editor.value.done }

        val saved = runBlocking { txns.observeAll().first() }.single()
        assertEquals(Money(48_650), saved.amount)
        assertEquals(DefaultSeed.FOOD, saved.categoryId)
        assertEquals(TxnSource.MANUAL, saved.source)
        assertEquals(TxnStatus.VERIFIED, saved.status)
    }

    @Test fun `add to a group preselects it, and the group is saved and kept on edit`() {
        val groups = app.hisaab.data.repository.RoomTxnGroupRepository(db, clock)
        val dmart = runBlocking { groups.add(app.hisaab.core.model.TxnGroup(name = "DMart", icon = "local_mall", color = "BLUE")) }
        val vm = vm(groupId = dmart)
        assertEquals(dmart, vm.form().groupId)
        waitFor { vm.state.value.groups.any { it.id == dmart } }
        vm.setAmount("120")
        vm.setCategory(DefaultSeed.FOOD)
        vm.save()
        waitFor { vm.editor.value.done }
        val saved = runBlocking { txns.observeAll().first() }.single()
        assertEquals(dmart, saved.groupId)

        val edit = vm(id = saved.id)
        assertEquals(dmart, edit.form().groupId)
        edit.setGroup(null)
        edit.save()
        waitFor { edit.editor.value.done }
        assertEquals(null, runBlocking { txns.get(saved.id) }!!.groupId)
    }

    @Test fun `new group from the editor is created and selected`() {
        val vm = vm()
        var error: String? = "pending"
        vm.createGroup("Card Nov", "credit_card", "VIOLET") { error = it }
        waitFor { error != "pending" }
        assertEquals(null, error)
        val id = vm.form().groupId!!
        assertEquals("Card Nov", runBlocking { app.hisaab.data.repository.RoomTxnGroupRepository(db, clock).get(id) }!!.name)

        error = "pending"
        vm.createGroup("card nov", "folder", "BLUE") { error = it }
        waitFor { error != "pending" }
        assertTrue(error!!.contains("already exists"))
    }

    /** Regression: the field used to read back through an async flow, so "486.50" typed fast became "4806". */
    @Test fun `typing reads back synchronously`() {
        val vm = vm()
        "486.50".forEach { ch -> vm.setAmount(vm.form().amountText + ch) }
        assertEquals("486.50", vm.form().amountText)
    }

    @Test fun `saving an incomplete form only shows errors`() {
        val vm = vm()
        vm.save()
        assertTrue(vm.editor.value.showErrors)
        assertFalse(vm.editor.value.done)
        assertEquals(0, runBlocking { txns.observeAll().first() }.size)
    }

    @Test fun `merchant fills the category until the user picks one`() {
        val vm = vm()
        vm.setMerchant("Uber India")
        waitFor { vm.form().categoryId == DefaultSeed.TRANSPORT }
        assertEquals(DefaultSeed.TRANSPORT, vm.editor.value.suggestedCategoryId)

        vm.setCategory(DefaultSeed.TRAVEL)
        vm.setMerchant("Swiggy")
        waitFor { vm.editor.value.suggestedCategoryId == DefaultSeed.FOOD }
        assertEquals("a chosen category is never overwritten", DefaultSeed.TRAVEL, vm.form().categoryId)
    }

    @Test fun `correcting the suggestion teaches a rule`() {
        val vm = vm()
        vm.setAmount("320")
        vm.setMerchant("Zomato Hyperpure")
        waitFor { vm.editor.value.suggestedCategoryId == DefaultSeed.FOOD }
        vm.setCategory(DefaultSeed.GROCERIES)
        vm.save()
        waitFor { vm.editor.value.done }

        val learned = runBlocking { rules.suggest("zomato hyperpure") }!!
        assertEquals(DefaultSeed.GROCERIES, learned.categoryId)
        assertEquals(RuleOrigin.LEARNED, learned.origin)
    }

    @Test fun `switching to income clears an expense category`() {
        val vm = vm()
        vm.setCategory(DefaultSeed.FOOD)
        vm.setType(TxnType.REFUND)
        assertEquals("refunds use expense categories", DefaultSeed.FOOD, vm.form().categoryId)
        vm.setType(TxnType.INCOME)
        waitFor { vm.state.value.categories.all { it.kind == app.hisaab.core.model.CategoryKind.INCOME } }
        assertNull(vm.form().categoryId)
    }

    @Test fun `account picks a matching payment method`() {
        val card = runBlocking { accounts.add(Account(name = "Card", type = AccountType.CREDIT_CARD)) }
        val vm = vm()
        waitFor { vm.state.value.accounts.isNotEmpty() }
        vm.setAccount(card)
        assertEquals(PaymentMethod.CREDIT_CARD, vm.form().paymentMethod)
        vm.setPaymentMethod(PaymentMethod.UPI)
        vm.setAccount(null)
        assertEquals("the user's choice sticks", PaymentMethod.UPI, vm.form().paymentMethod)
    }

    @Test fun `transfer between accounts`() {
        val bank = runBlocking { accounts.add(Account(name = "Bank", type = AccountType.SAVINGS)) }
        val cash = runBlocking { accounts.add(Account(name = "Cash", type = AccountType.CASH)) }
        val vm = vm(type = "TRANSFER")
        vm.setAmount("2000")
        vm.setAccount(bank)
        vm.setToAccount(cash)
        vm.save()
        waitFor { vm.editor.value.done }
        val balances = runBlocking { accounts.observeBalances().first() }.associate { it.accountId to it.balance }
        assertEquals(Money(-200_000), balances[bank])
        assertEquals(Money(200_000), balances[cash])
    }

    @Test fun `editing an SMS transaction keeps its source and refs`() {
        val id = runBlocking {
            (txns.add(expense().copy(source = TxnSource.SMS, status = TxnStatus.UNVERIFIED, upiRef = "5309", smsSender = "AD-HDFCBK")) as InsertResult.Inserted).id
        }
        val vm = vm(id = id)
        assertTrue(vm.editor.value.isEdit)
        vm.setCategory(DefaultSeed.GROCERIES)
        vm.save()
        waitFor { vm.editor.value.done }
        val t = runBlocking { txns.get(id) }!!
        assertEquals(DefaultSeed.GROCERIES, t.categoryId)
        assertEquals(TxnSource.SMS, t.source)
        assertEquals(TxnStatus.UNVERIFIED, t.status)
        assertEquals("5309", t.upiRef)
        assertEquals(now, t.occurredAt)
    }

    @Test fun `delete from the editor`() {
        val id = runBlocking { (txns.add(expense()) as InsertResult.Inserted).id }
        val vm = vm(id = id)
        vm.delete()
        waitFor { vm.editor.value.done }
        assertNull(runBlocking { txns.get(id) })
    }

    @Test fun `editing a missing transaction closes the screen`() {
        val vm = vm(id = 999)
        assertTrue(vm.editor.value.done)
    }

    private fun past(
        merchant: String?, category: Long, method: PaymentMethod, account: Long? = null,
        status: TxnStatus = TxnStatus.VERIFIED, source: TxnSource = TxnSource.MANUAL,
    ) = runBlocking {
        txns.add(expense(categoryId = category, accountId = account).copy(merchant = merchant, paymentMethod = method, status = status, source = source))
    }

    @Test fun `category fills the usual payment method and account`() {
        val bank = runBlocking { accounts.add(Account(name = "Bank", type = AccountType.SAVINGS)) }
        repeat(2) { past(null, DefaultSeed.GROCERIES, PaymentMethod.CASH) }
        repeat(3) { past(null, DefaultSeed.FOOD, PaymentMethod.UPI, bank) }
        val vm = vm()
        assertEquals("starts with the overall habit", bank, vm.form().accountId)
        vm.setCategory(DefaultSeed.GROCERIES)
        assertEquals(PaymentMethod.CASH, vm.form().paymentMethod)
        assertNull(vm.form().accountId)
        vm.setCategory(DefaultSeed.FOOD)
        assertEquals(PaymentMethod.UPI, vm.form().paymentMethod)
        assertEquals(bank, vm.form().accountId)
        waitFor { vm.state.value.frequentCategoryIds.isNotEmpty() }
        assertEquals(listOf(DefaultSeed.FOOD, DefaultSeed.GROCERIES), vm.state.value.frequentCategoryIds)

        vm.setPaymentMethod(PaymentMethod.CASH)
        assertNull("the account follows the chosen method", vm.form().accountId)
        vm.setAccount(bank)
        vm.setCategory(DefaultSeed.GROCERIES)
        assertEquals("both picks stay", PaymentMethod.CASH to bank, vm.form().paymentMethod to vm.form().accountId)
    }

    @Test fun `tapping a past name fills category and payment but not the amount`() {
        past("Corner Biscuit", DefaultSeed.GROCERIES, PaymentMethod.CASH)
        repeat(3) { past("Something else", DefaultSeed.FOOD, PaymentMethod.UPI) }
        val vm = vm()
        vm.setMerchant("bisc")
        assertEquals(listOf("Corner Biscuit"), vm.editor.value.merchantSuggestions)
        vm.pickMerchant("Corner Biscuit")
        waitFor { vm.form().categoryId == DefaultSeed.GROCERIES }
        assertEquals("Corner Biscuit", vm.form().merchant)
        assertEquals(PaymentMethod.CASH, vm.form().paymentMethod)
        assertEquals("", vm.form().amountText)
        assertTrue(vm.editor.value.merchantSuggestions.isEmpty())

        vm.setMerchant("")
        assertNull("clearing the name clears the category it filled", vm.form().categoryId)
        vm.setCategory(DefaultSeed.TRAVEL)
        vm.setMerchant("x")
        vm.setMerchant("")
        assertEquals("a picked category stays", DefaultSeed.TRAVEL, vm.form().categoryId)
    }

    @Test fun `the method assumed for recurring entries isn't learned`() {
        past(null, DefaultSeed.RENT, PaymentMethod.BANK_TRANSFER)
        repeat(3) { past(null, DefaultSeed.RENT, PaymentMethod.OTHER, source = TxnSource.RECURRING) }
        val vm = vm()
        vm.setCategory(DefaultSeed.RENT)
        assertEquals(PaymentMethod.BANK_TRANSFER, vm.form().paymentMethod)
    }

    @Test fun `unconfirmed, unknown and archived payments aren't learned`() {
        val old = runBlocking { accounts.add(Account(name = "Old", type = AccountType.SAVINGS)).also { accounts.setArchived(it, true) } }
        past(null, DefaultSeed.FOOD, PaymentMethod.CASH)
        repeat(2) { past(null, DefaultSeed.FOOD, PaymentMethod.CREDIT_CARD, status = TxnStatus.UNVERIFIED) }
        repeat(2) { past(null, DefaultSeed.FOOD, PaymentMethod.OTHER, source = TxnSource.SMS) }
        repeat(2) { past(null, DefaultSeed.FOOD, PaymentMethod.DEBIT_CARD, old) }
        assertEquals(PaymentMethod.CASH, vm().form().paymentMethod)
    }

    @Test fun `editing changes nothing by itself, and a transfer starts without a learned account`() {
        val bank = runBlocking { accounts.add(Account(name = "Bank", type = AccountType.SAVINGS)) }
        repeat(3) { past(null, DefaultSeed.GROCERIES, PaymentMethod.UPI, bank) }
        val id = runBlocking { (txns.add(expense().copy(paymentMethod = PaymentMethod.CASH)) as InsertResult.Inserted).id }
        val edit = vm(id = id)
        edit.setCategory(DefaultSeed.GROCERIES)
        assertEquals(PaymentMethod.CASH, edit.form().paymentMethod)
        assertNull(edit.form().accountId)

        val new = vm()
        assertEquals(bank, new.form().accountId)
        new.setType(TxnType.TRANSFER)
        assertNull(new.form().accountId)
    }
}
