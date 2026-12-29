package app.hisaab.feature.transactions.editor

import androidx.compose.runtime.snapshots.Snapshot
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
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
import app.hisaab.domain.receipt.ReceiptDraft
import app.hisaab.domain.repository.InsertResult
import app.hisaab.receipt.ReceiptPhotos
import app.hisaab.receipt.ReceiptProgress
import app.hisaab.receipt.ReceiptReader
import app.hisaab.receipt.ScannedReceipt
import app.hisaab.receipt.SharedReceipt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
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

    /** Runs the editor only on the test's thread, inside [waitFor], as a phone runs it only on the main thread. */
    private val main = StandardTestDispatcher()
    private val collectors = CoroutineScope(Job() + Dispatchers.Default)
    private val opened = mutableListOf<TransactionEditorViewModel>()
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
        // Before the database closes, or their queries fail and disturb the next test.
        opened.forEach { it.viewModelScope.cancel() }
        collectors.cancel()
        Dispatchers.resetMain()
    }

    private val context: android.content.Context get() = androidx.test.core.app.ApplicationProvider.getApplicationContext()
    private val image = android.net.Uri.parse("content://gallery/1")
    private var draft: ReceiptDraft? = null
    private val announced = java.util.concurrent.CopyOnWriteArrayList<Int>()
    private var reader = ReceiptReader { uri, _ -> draft?.takeIf { uri == image }?.let { ScannedReceipt(it, null) } }

    private fun vm(type: String = "EXPENSE", id: Long = 0, groupId: Long = 0, shared: Boolean = false): TransactionEditorViewModel {
        val photos = ReceiptPhotos(context)
        val vm = TransactionEditorViewModel(
            SavedStateHandle(mapOf("type" to type, "id" to id, "groupId" to groupId, "shared" to shared)),
            txns, RoomCategoryRepository(db, clock), accounts, rules, app.hisaab.data.repository.RoomTxnGroupRepository(db, clock), clock,
            reader,
            SharedReceipt(photos).apply { if (shared) offer(image) },
            budgetAlerts { s, _ -> announced += s.pct },
        )
        opened += vm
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

    @Test fun `saving checks the budgets`() {
        runBlocking { app.hisaab.data.repository.BudgetRepository(db).set(DefaultSeed.FOOD, Money(500_00)) }
        val vm = vm()
        vm.setAmount("450")
        vm.setCategory(DefaultSeed.FOOD)
        vm.save()
        waitFor { announced.isNotEmpty() }
        assertEquals(listOf(90), announced.toList())
    }

    private val paid = ReceiptDraft(
        amount = Money(50_000),
        amountOptions = listOf(Money(250_000)),
        date = java.time.LocalDate.of(2026, 11, 5),
        time = java.time.LocalTime.of(19, 42),
        merchant = "Swiggy",
        paymentMethod = PaymentMethod.CREDIT_CARD,
        upiRef = "635812904417",
    )

    private fun TransactionEditorViewModel.scan(d: ReceiptDraft?) = apply {
        draft = d
        scanReceipt(image)
        waitFor { editor.value.receipt?.scanning != true }
        settle()
    }

    /** Waits until only the state flow is running, so the duplicate check has finished. */
    private fun TransactionEditorViewModel.settle() =
        waitFor { viewModelScope.coroutineContext.job.children.count { it.isActive } <= 1 }

    @Test fun `a receipt fills the form but saves nothing until the user does`() {
        val vm = vm().scan(paid)
        assertEquals("500", vm.form().amountText.removeSuffix(".00"))
        assertEquals(java.time.LocalDate.of(2026, 11, 5), vm.form().date)
        assertEquals(java.time.LocalTime.of(19, 42), vm.form().time)
        assertEquals("Swiggy", vm.form().merchant)
        assertEquals(PaymentMethod.CREDIT_CARD, vm.form().paymentMethod)
        waitFor { vm.form().categoryId != null } // built-in rule for Swiggy
        assertTrue(runBlocking { txns.observeAll().first() }.isEmpty())

        vm.pickReceiptAmount(Money(250_000))
        vm.save()
        waitFor { vm.editor.value.done }
        val saved = runBlocking { txns.observeAll().first() }.single()
        assertEquals(Money(250_000), saved.amount)
        assertEquals("635812904417", saved.upiRef)
        assertEquals(TxnSource.MANUAL, saved.source)
    }

    @Test fun `a scan shows its progress, and stopping it leaves an empty form`() {
        val preview = android.graphics.Bitmap.createBitmap(10, 10, android.graphics.Bitmap.Config.ARGB_8888)
        val finish = kotlinx.coroutines.CompletableDeferred<Unit>()
        lateinit var report: (ReceiptProgress) -> Unit
        reader = ReceiptReader { _, onProgress ->
            report = onProgress
            onProgress(ReceiptProgress(preview))
            onProgress(ReceiptProgress(preview, read = 3))
            finish.await()
            ScannedReceipt(paid, preview)
        }
        val vm = vm()
        vm.scanReceipt(image)
        waitFor { vm.editor.value.receipt?.progress?.read == 3 }
        assertTrue(vm.editor.value.receipt!!.scanning)

        vm.stopScan()
        report(ReceiptProgress(preview, read = 4))
        finish.complete(Unit)
        vm.settle()
        assertNull("late progress is ignored", vm.editor.value.receipt)
        assertEquals("", vm.form().amountText)
    }

    @Test fun `a fast scan is still shown for a moment`() {
        val vm = vm()
        draft = paid
        vm.scanReceipt(image)
        main.scheduler.advanceTimeBy(700)
        assertTrue(vm.editor.value.receipt!!.scanning)
        waitFor { vm.editor.value.receipt?.scanning == false }
        assertEquals("Swiggy", vm.form().merchant)
    }

    @Test fun `stopping too late keeps the receipt with the form it filled in`() {
        val vm = vm().scan(paid)
        vm.stopScan()
        assertEquals(paid, vm.editor.value.receipt?.draft)
        assertEquals("Swiggy", vm.form().merchant)
    }

    @Test fun `a receipt never replaces what the user typed, but a second scan replaces the first`() {
        val vm = vm()
        vm.setMerchant("My shop")
        vm.setPaymentMethod(PaymentMethod.CASH)
        vm.scan(paid)
        assertEquals("My shop", vm.form().merchant)
        assertEquals(PaymentMethod.CASH, vm.form().paymentMethod)
        vm.scan(paid.copy(amount = Money(8_050)))
        assertEquals("80.50", vm.form().amountText)
        vm.setAmount("99")
        vm.setDate(java.time.LocalDate.of(2026, 11, 1))
        vm.scan(paid)
        assertEquals("99", vm.form().amountText)
        assertEquals(java.time.LocalDate.of(2026, 11, 1), vm.form().date)
    }

    @Test fun `a second scan replaces the payment method of the first, but not one the user picked`() {
        val vm = vm().scan(paid)
        vm.scan(paid.copy(paymentMethod = PaymentMethod.CASH))
        assertEquals(PaymentMethod.CASH, vm.form().paymentMethod)
        vm.scan(paid.copy(merchant = "Corner shop", paymentMethod = null))
        assertEquals("the usual default", PaymentMethod.UPI, vm.form().paymentMethod)
        vm.setPaymentMethod(PaymentMethod.DEBIT_CARD)
        vm.scan(paid)
        assertEquals(PaymentMethod.DEBIT_CARD, vm.form().paymentMethod)
    }

    @Test fun `closing the receipt keeps its reference while the form holds its amount`() {
        fun refAfter(change: TransactionEditorViewModel.() -> Unit): String? {
            val vm = vm().scan(paid)
            vm.closeReceipt()
            vm.change()
            vm.setCategory(DefaultSeed.FOOD)
            vm.save()
            waitFor { vm.editor.value.done }
            return runBlocking { txns.observeAll().first() }.maxBy { it.id }.upiRef
        }
        assertNull(refAfter { setAmount("99") })
        assertEquals("635812904417", refAfter { })
    }

    @Test fun `the duplicate warning follows the type`() {
        vm().scan(paid).run {
            setCategory(DefaultSeed.FOOD)
            save()
            waitFor { editor.value.done }
        }
        val vm = vm().scan(paid)
        waitFor { vm.editor.value.receipt?.duplicate != null }
        vm.setType(TxnType.INCOME)
        waitFor { vm.editor.value.receipt!!.duplicate == null }
    }

    private val bill = paid.copy(
        lines = listOf(
            app.hisaab.core.model.BillLine("Rice", Money(30_000)),
            app.hisaab.core.model.BillLine("Mop", Money(15_000)),
            app.hisaab.core.model.BillLine("Tax", Money(5_000), app.hisaab.core.model.BillLineKind.TAX),
        ),
    )

    @Test fun `items are filed as last time, and tax starts in Taxes`() {
        vm().scan(bill).run {
            assertEquals(listOf(null, null, DefaultSeed.TAXES), form().lines.map { it.categoryId })
            setCategory(DefaultSeed.FOOD)
            setLineCategory(setOf(1), DefaultSeed.SHOPPING)
            setLine(3, app.hisaab.core.model.BillLine("Bag", Money(500)))
            removeLine(3)
            save()
            waitFor { editor.value.done }
        }
        val again = vm().scan(bill.copy(upiRef = null))
        assertEquals(listOf(null, DefaultSeed.SHOPPING, DefaultSeed.TAXES), again.form().lines.map { it.categoryId })
        // A choice made here isn't undone by changing the shop.
        again.setLineCategory(setOf(1), DefaultSeed.FOOD)
        again.setMerchant("Elsewhere")
        assertEquals(DefaultSeed.FOOD, again.form().lines[1].categoryId)
    }

    @Test fun `items can go to the expense the bank's SMS already recorded`() {
        val id = runBlocking {
            txns.add(
                expense(50_000, at = java.time.Instant.parse("2026-11-05T14:12:00Z"), categoryId = DefaultSeed.OTHER_EXPENSE)
                    .copy(source = TxnSource.SMS, status = TxnStatus.UNVERIFIED, upiRef = paid.upiRef, merchant = "SWIGGY LTD"),
            )
            txns.observeAll().first().single().id
        }
        val vm = vm().scan(bill)
        waitFor { vm.editor.value.receipt?.duplicate?.single?.id == id }
        vm.setCategory(DefaultSeed.FOOD)
        vm.addItemsToDuplicate()
        waitFor { vm.editor.value.done }
        val saved = runBlocking { txns.observeAll().first() }.single()
        assertEquals(listOf("Rice", "Mop", "Tax"), saved.lines.map { it.name })
        assertEquals(DefaultSeed.FOOD, saved.categoryId)
        assertEquals("SWIGGY LTD", saved.merchant)
        assertEquals(TxnStatus.VERIFIED, saved.status)
        assertEquals(TxnSource.SMS, saved.source)
    }

    @Test fun `a photo left by a cancelled camera is deleted`() {
        val file = java.io.File(context.cacheDir, "receipts/photo.jpg").apply { parentFile!!.mkdirs(); writeText("photo") }
        // As FileProvider would build it; it can't on Windows.
        ReceiptPhotos(context).delete(android.net.Uri.parse("content://${context.packageName}.receipts/receipts/photo.jpg"))
        assertTrue(!file.exists())
    }

    @Test fun `a doubtful amount stays blank, and a past day without a time is noon`() {
        val vm = vm().scan(paid.copy(amount = null, time = null))
        assertEquals("", vm.form().amountText)
        assertEquals(java.time.LocalTime.NOON, vm.form().time)
    }

    @Test fun `warns about the same payment and still saves it when asked`() {
        vm().scan(paid).run {
            assertNull(editor.value.receipt!!.duplicate)
            setCategory(DefaultSeed.FOOD)
            save()
            waitFor { editor.value.done }
        }
        // Same reference, another amount.
        val again = vm().scan(paid.copy(amount = Money(7_700)))
        waitFor { again.editor.value.receipt?.duplicate != null }
        again.setCategory(DefaultSeed.FOOD)
        again.save()
        waitFor { again.editor.value.askAbout != null }
        assertEquals("nothing is saved before the answer", 1, runBlocking { txns.observeAll().first() }.size)
        again.saveAsNew()
        waitFor { again.editor.value.done }
        val saved = runBlocking { txns.observeAll().first() }
        assertEquals(2, saved.size)
        assertEquals(listOf("635812904417"), saved.mapNotNull { it.upiRef })
        // No reference: the same amount on the same day is enough, and the warning follows the form.
        val third = vm().scan(paid.copy(upiRef = null))
        waitFor { third.editor.value.receipt?.duplicate?.single?.amount == Money(50_000) }
        third.setAmount("501")
        waitFor { third.editor.value.receipt!!.duplicate == null }
    }

    @Test fun `warns about a bill added by hand to a group`() {
        val group = runBlocking { app.hisaab.data.repository.RoomTxnGroupRepository(db, clock).add(app.hisaab.core.model.TxnGroup(name = "Vadodara", icon = "flight", color = "blue")) }
        vm(groupId = group).run {
            setAmount("500")
            setMerchant("Swiggy instamart")
            setDate(java.time.LocalDate.of(2026, 11, 5))
            setCategory(DefaultSeed.FOOD)
            save()
            waitFor { editor.value.done }
        }
        val vm = vm().scan(bill)
        assertEquals("Swiggy instamart", vm.editor.value.receipt?.duplicate?.single?.merchant)
        assertEquals(group, vm.editor.value.receipt?.duplicate?.single?.groupId)

        // Save asks too, even with the card closed. Cancelling saves nothing; adding the items keeps one expense.
        vm.closeReceipt()
        vm.setCategory(DefaultSeed.FOOD)
        vm.save()
        waitFor { vm.editor.value.askAbout != null }
        vm.dismissAsk()
        assertTrue(!vm.editor.value.saving && !vm.editor.value.done)
        vm.save()
        waitFor { vm.editor.value.askAbout != null }
        vm.addItemsToDuplicate()
        waitFor { vm.editor.value.done }
        val saved = runBlocking { txns.observeAll().first() }.single()
        assertEquals(3, saved.lines.size)
        assertEquals(group, saved.groupId)
    }

    @Test fun `asks about a bill entered item by item in a group`() {
        val group = runBlocking { app.hisaab.data.repository.RoomTxnGroupRepository(db, clock).add(app.hisaab.core.model.TxnGroup(name = "Corner shop", icon = "flight", color = "blue")) }
        listOf("300", "150", "50").forEach { amount ->
            vm(groupId = group).run {
                setAmount(amount)
                setDate(java.time.LocalDate.of(2026, 11, 5))
                setCategory(DefaultSeed.FOOD)
                save()
                waitFor { editor.value.done }
            }
        }
        val vm = vm().scan(bill)
        assertEquals("Corner shop", vm.editor.value.receipt?.duplicate?.groupName)
        assertEquals(3, vm.editor.value.receipt?.duplicate?.entries?.size)
        vm.setCategory(DefaultSeed.FOOD)
        vm.save()
        waitFor { vm.editor.value.askAbout != null }
        vm.addItemsToDuplicate() // Not one expense, so there is nothing to add them to.
        assertEquals(3, runBlocking { txns.observeAll().first() }.size)
    }

    @Test fun `typing an expense by hand never asks`() {
        repeat(2) {
            vm().run {
                setAmount("20")
                setCategory(DefaultSeed.FOOD)
                save()
                waitFor { editor.value.done }
            }
        }
        assertEquals(2, runBlocking { txns.observeAll().first() }.size)
    }

    @Test fun `unreadable receipts leave the form alone and say so`() {
        val vm = vm().scan(null)
        assertNull(vm.editor.value.receipt)
        assertEquals("Couldn't open that image", vm.editor.value.message)
        vm.scan(ReceiptDraft())
        assertTrue(vm.editor.value.message!!.startsWith("Couldn't read"))
        assertEquals("", vm.form().amountText)
    }

    @Test fun `an image shared by another app is read on opening`() {
        draft = paid
        val vm = vm(shared = true)
        waitFor { vm.form().merchant == "Swiggy" }
    }

    @Test fun `only content links from other apps are accepted`() {
        val photos = ReceiptPhotos(context)
        val shared = SharedReceipt(photos)
        shared.offer(android.net.Uri.parse("file:///data/data/app.hisaab/databases/hisaab.db"))
        assertNull(shared.waiting.value)
        shared.offer(android.net.Uri.parse("content://${context.packageName}.receipts/receipts/x.jpg"))
        assertNull(shared.waiting.value)
        shared.offer(image)
        assertEquals(image, shared.take())
        // A photo taken here is our own file, and is fine.
        val own = android.net.Uri.parse("content://${context.packageName}.receipts/receipts/x.jpg")
        shared.scan(own)
        assertEquals(own, shared.take())
        assertNull(shared.take())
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

    @Test fun `adding items to an expense gives it the reference and what was typed`() {
        fun entered(ref: String?) = runBlocking {
            (txns.add(expense(50_000, at = java.time.Instant.parse("2026-11-05T14:12:00Z"), categoryId = DefaultSeed.FOOD).copy(upiRef = ref, notes = "Lunch"))
                as app.hisaab.domain.repository.InsertResult.Inserted).id
        }
        fun addItems(id: Long) = vm().scan(bill).run {
            waitFor { editor.value.receipt?.duplicate?.single?.id == id }
            setNotes("With Asha")
            setCategory(DefaultSeed.SHOPPING)
            addItemsToDuplicate()
            waitFor { editor.value.done }
            runBlocking { txns.get(id) }!!
        }
        val first = addItems(entered(null))
        assertEquals("635812904417", first.upiRef)
        assertEquals("Lunch\nWith Asha", first.notes)
        assertEquals(DefaultSeed.SHOPPING, first.categoryId)
        assertEquals(3, first.lines.size)
    }

    @Test fun `a reference another entry already has doesn't stop the items`() {
        val id = runBlocking {
            // The same reference, too far away in time to be the match.
            txns.add(expense(1_000, at = java.time.Instant.parse("2026-09-01T10:00:00Z"), categoryId = DefaultSeed.FOOD).copy(upiRef = paid.upiRef))
            (txns.add(expense(50_000, at = java.time.Instant.parse("2026-11-05T14:12:00Z"), categoryId = DefaultSeed.FOOD))
                as app.hisaab.domain.repository.InsertResult.Inserted).id
        }
        val vm = vm().scan(bill)
        waitFor { vm.editor.value.receipt?.duplicate?.single?.id == id }
        vm.addItemsToDuplicate()
        waitFor { vm.editor.value.done }
        val saved = runBlocking { txns.get(id) }!!
        assertNull(saved.upiRef)
        assertEquals(3, saved.lines.size)
    }

    @Test fun `an archived category isn't used for new items, and an old bill still shows it`() {
        vm().scan(bill).run {
            setCategory(DefaultSeed.FOOD)
            setLineCategory(setOf(1), DefaultSeed.SHOPPING)
            save()
            waitFor { editor.value.done }
        }
        val old = runBlocking {
            db.categoryDao().update(db.categoryDao().getById(DefaultSeed.SHOPPING)!!.copy(isArchived = true))
            txns.observeAll().first().single().id
        }
        assertNull(vm().scan(bill.copy(upiRef = null)).form().lines[1].categoryId)
        val edit = vm(id = old)
        waitFor { edit.state.value.categories.any { it.id == DefaultSeed.SHOPPING } }
    }

    @Test fun `huge item amounts don't crash the form`() {
        val vm = vm()
        vm.setAmount("90000000000000000")
        vm.setLine(0, app.hisaab.core.model.BillLine("Off", Money(-Long.MAX_VALUE)))
        assertNull(vm.form().unexplained)
        assertNull(parseLineAmount("900000000000000", "INR"))
        assertEquals(Money(-2_000), parseLineAmount("-20", "INR"))
    }

    @Test fun `a waiting photo is deleted when another image replaces it`() {
        val file = java.io.File(context.cacheDir, "receipts/waiting.jpg").apply { parentFile!!.mkdirs(); writeText("photo") }
        val photo = android.net.Uri.parse("content://${context.packageName}.receipts/receipts/waiting.jpg")
        val shared = SharedReceipt(ReceiptPhotos(context))
        shared.scan(photo)
        shared.offer(android.net.Uri.parse("content://0@${context.packageName}.receipts/receipts/waiting.jpg"))
        assertTrue(file.exists())
        shared.offer(image)
        assertFalse(file.exists())
        assertEquals(image, shared.take())
    }
}
