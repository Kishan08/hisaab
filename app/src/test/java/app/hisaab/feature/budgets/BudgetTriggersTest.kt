package app.hisaab.feature.budgets

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.hisaab.core.model.Money
import app.hisaab.core.model.TxnStatus
import app.hisaab.data.DbTest
import app.hisaab.data.database.DefaultSeed
import app.hisaab.data.preferences.UserPreferencesRepository
import app.hisaab.data.repository.BudgetRepository
import app.hisaab.data.repository.RecurringRepository
import app.hisaab.data.repository.RoomAccountRepository
import app.hisaab.data.repository.RoomCategoryRepository
import app.hisaab.data.repository.RoomTransactionRepository
import app.hisaab.data.repository.RoomTxnGroupRepository
import app.hisaab.domain.analytics.AnalyticsSource
import app.hisaab.domain.budgets.BudgetStatus
import app.hisaab.domain.repository.InsertResult
import app.hisaab.feature.categories.CategoryEditorViewModel
import app.hisaab.feature.review.ReviewViewModel
import app.hisaab.feature.transactions.detail.TransactionDetailViewModel
import app.hisaab.notifications.BudgetNotifier
import app.hisaab.notifications.Notifier
import app.hisaab.testing.InMemoryDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList

/** Screens that add to this month's spending check the budgets, and ones that change a limit take its alert down. */
@RunWith(AndroidJUnit4::class)
class BudgetTriggersTest : DbTest() {
    private val collectors = CoroutineScope(Job() + Dispatchers.Default)
    private val opened = mutableListOf<ViewModel>()
    private val announced = CopyOnWriteArrayList<Int>()
    private val cleared = CopyOnWriteArrayList<Long>()
    private val recorder = object : BudgetNotifier {
        override fun budgetReached(status: BudgetStatus, categoryName: String?) { announced += status.pct }
        override fun cancelBudget(budgetId: Long) { cleared += budgetId }
    }
    private val txns by lazy { RoomTransactionRepository(db, clock) }
    private val categories by lazy { RoomCategoryRepository(db, clock) }
    private val accounts by lazy { RoomAccountRepository(db, clock) }
    private val recurring by lazy { RecurringRepository(db, clock) }
    private val budgets by lazy { BudgetRepository(db) }
    private val alerts by lazy { budgetAlerts(notifier = recorder) }
    private val notifier by lazy { Notifier(ApplicationProvider.getApplicationContext(), UserPreferencesRepository(InMemoryDataStore())) }

    @Before fun setUp() = Dispatchers.setMain(Dispatchers.Unconfined)

    @After fun tearDown() {
        // Before the database closes, or their queries fail and disturb the next test.
        opened.forEach { it.viewModelScope.cancel() }
        collectors.cancel()
        Dispatchers.resetMain()
    }

    private suspend fun waitFor(condition: () -> Boolean) = withTimeout(5_000) { while (!condition()) delay(10) }

    /** A food budget of 1,000 and one unconfirmed expense of 900. */
    private suspend fun waiting(): Long {
        budgets.set(DefaultSeed.FOOD, Money(1_000_00))
        return (txns.add(expense(amount = 900_00).copy(status = TxnStatus.UNVERIFIED)) as InsertResult.Inserted).id
    }

    private suspend fun review(): ReviewViewModel {
        val vm = ReviewViewModel(txns, recurring, notifier, alerts, categories, accounts, clock).also { opened += it }
        collectors.launch { vm.state.collect {} }
        waitFor { vm.state.value.items.isNotEmpty() }
        return vm
    }

    private fun detail(id: Long) =
        TransactionDetailViewModel(SavedStateHandle(mapOf("id" to id)), txns, categories, accounts, clock, db, recurring, notifier, alerts).also { opened += it }

    private fun announces(act: suspend (Long) -> Unit) = runBlocking {
        act(waiting())
        waitFor { announced.isNotEmpty() }
        assertEquals(listOf(90), announced.toList())
    }

    @Test fun `confirming in review`() = announces { review().confirm(it) }

    @Test fun `confirming all in review`() = announces { review().confirmAll() }

    @Test fun `keeping both in review`() = announces { review().keepBoth(it) }

    @Test fun `confirming on the transaction's page`() = announces { detail(it).confirm() }

    @Test fun `keeping both on the transaction's page`() = announces { detail(it).keepBoth() }

    @Test fun `changing or removing a limit takes its alert down`() = runBlocking {
        budgets.set(DefaultSeed.FOOD, Money(1_000_00))
        val id = budgets.observeAll().first().single().id
        val vm = BudgetsViewModel(AnalyticsSource(txns, categories, accounts, RoomTxnGroupRepository(db, clock), clock), txns, budgets, alerts).also { opened += it }
        collectors.launch { vm.state.collect {} }
        waitFor { vm.state.value.categories.isNotEmpty() }
        vm.save(DefaultSeed.FOOD, Money(2_000_00)).join()
        assertEquals(listOf(id), cleared.toList())
        vm.remove(vm.state.value.categories.single()).join()
        assertEquals(listOf(id, id), cleared.toList())
        assertTrue(budgets.observeAll().first().isEmpty())
    }

    @Test fun `deleting a category finds its budget and takes the alert down`() = runBlocking {
        budgets.set(DefaultSeed.PETS, Money(500_00))
        val id = budgets.observeAll().first().single().id
        val vm = CategoryEditorViewModel(SavedStateHandle(mapOf("id" to DefaultSeed.PETS)), categories, budgets, alerts).also { opened += it }
        waitFor { vm.state.original != null }
        vm.requestDelete()
        waitFor { vm.state.deletePrompt != null }
        assertEquals(id, vm.state.budgetId)
        vm.delete()
        waitFor { vm.state.done }
        assertEquals(listOf(id), cleared.toList())
    }
}
