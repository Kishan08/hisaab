package app.hisaab.feature.transactions

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.hisaab.core.model.Account
import app.hisaab.core.model.Category
import app.hisaab.core.model.Transaction
import app.hisaab.core.model.TxnStatus
import app.hisaab.core.model.TxnType
import app.hisaab.core.ui.Lookups
import app.hisaab.core.ui.SnapshotValue
import app.hisaab.domain.repository.AccountRepository
import app.hisaab.domain.repository.CategoryRepository
import app.hisaab.domain.repository.TransactionRepository
import app.hisaab.domain.repository.TxnGroupRepository
import app.hisaab.core.model.TxnGroup
import app.hisaab.domain.transactions.ListEntries
import app.hisaab.domain.transactions.ListEntry
import app.hisaab.domain.transactions.PeriodFilter
import app.hisaab.core.model.investmentIds
import app.hisaab.domain.transactions.Totals
import app.hisaab.domain.transactions.TransactionFilter
import app.hisaab.domain.transactions.TransactionQuery
import app.hisaab.domain.transactions.TxnSort
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth
import javax.inject.Inject

data class TransactionsUiState(
    val loading: Boolean = true,
    val filter: TransactionFilter = TransactionFilter(),
    val items: List<Transaction> = emptyList(),
    val totals: Totals? = null,
    /** True when there are no transactions at all (as opposed to none matching the filter). */
    val isEmpty: Boolean = false,
    val lookups: Lookups = Lookups(),
    /** [items] with grouped transactions collapsed; sorted the same way. */
    val entries: List<ListEntry> = emptyList(),
    val groups: List<TxnGroup> = emptyList(),
    val categories: List<Category> = emptyList(),
    val accounts: List<Account> = emptyList(),
    val today: LocalDate = LocalDate.MIN,
)

@HiltViewModel
class TransactionsViewModel @Inject constructor(
    transactions: TransactionRepository,
    categories: CategoryRepository,
    accounts: AccountRepository,
    groups: TxnGroupRepository,
    private val clock: Clock,
) : ViewModel() {

    private val filter = MutableStateFlow(TransactionFilter())

    /** The search box reads this directly: text fields need synchronous state (see SnapshotValue). */
    val query = SnapshotValue("")

    val state: StateFlow<TransactionsUiState> = combine(
        transactions.observeAll(),
        categories.observeAll(),
        accounts.observeAll(includeArchived = true),
        groups.observeAll(),
        combine(filter, query.asFlow()) { f, q -> f.copy(query = q) },
    ) { all, cats, accts, grps, chosen ->
        val today = LocalDate.now(clock)
        val groupIds = grps.mapTo(HashSet()) { it.id }
        // A group deleted while it was in the filter drops out of it instead of leaving an empty list.
        val f = chosen.copy(groupIds = chosen.groupIds intersect groupIds)
        val items = TransactionQuery.apply(all, f, cats, YearMonth.from(today), clock.instant(), grps)
        // Filtering on one group lists its transactions directly; one collapsed row would hide them.
        val collapsible = if (f.groupIds.size == 1) groupIds - f.groupIds else groupIds
        // Under date headers each month gets its own group row (see TransactionList).
        val byDate = f.sort == TxnSort.NEWEST || f.sort == TxnSort.OLDEST
        TransactionsUiState(
            loading = false,
            filter = f,
            items = items,
            totals = Totals.of(items, cats.investmentIds()),
            isEmpty = all.isEmpty(),
            lookups = Lookups.of(cats, accts, grps),
            entries = ListEntries.build(items, collapsible) { t -> if (byDate) YearMonth.from(t.occurredAt.atZone(t.zoneId)) else null },
            groups = grps,
            categories = cats,
            accounts = accts,
            today = today,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TransactionsUiState())

    fun setQuery(q: String) = query.update { q.take(60) }
    fun setSort(sort: TxnSort) = filter.update { it.copy(sort = sort) }
    fun setPeriod(period: PeriodFilter) = filter.update { it.copy(period = period) }
    fun toggleType(type: TxnType) = filter.update { it.copy(types = it.types.toggle(type)) }
    fun setCategories(ids: Set<Long>) = filter.update { it.copy(categoryIds = ids) }
    fun toggleAccount(id: Long) = filter.update { it.copy(accountIds = it.accountIds.toggle(id)) }
    fun toggleGroup(id: Long) = filter.update { it.copy(groupIds = it.groupIds.toggle(id)) }
    fun toggleUnconfirmed() = filter.update {
        it.copy(statuses = if (TxnStatus.UNVERIFIED in it.statuses) emptySet() else setOf(TxnStatus.UNVERIFIED))
    }
    fun clearFilters() {
        query.value = ""
        filter.update { TransactionFilter(sort = it.sort) }
    }

    private fun <T> Set<T>.toggle(v: T) = if (v in this) this - v else this + v
}
