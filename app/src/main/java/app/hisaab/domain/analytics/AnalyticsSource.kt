package app.hisaab.domain.analytics

import app.hisaab.core.model.Transaction
import app.hisaab.core.ui.Lookups
import app.hisaab.domain.repository.AccountRepository
import app.hisaab.domain.repository.CategoryRepository
import app.hisaab.domain.repository.TransactionRepository
import app.hisaab.domain.repository.TxnGroupRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import java.time.Clock
import java.time.LocalDate
import javax.inject.Inject

/** Everything a dashboard needs, rebuilt whenever transactions, categories, accounts or groups change. */
class AnalyticsSnapshot(
    val ledger: Ledger,
    /** Every transaction (any status), newest first, for lists. */
    val all: List<Transaction>,
    val lookups: Lookups,
) {
    /** Category name for charts and insight sentences. */
    fun name(id: Long?): String = lookups.category(id)?.name ?: "Uncategorised"
}

class AnalyticsSource @Inject constructor(
    private val transactions: TransactionRepository,
    private val categories: CategoryRepository,
    private val accounts: AccountRepository,
    private val groups: TxnGroupRepository,
    private val clock: Clock,
) {
    val snapshots: Flow<AnalyticsSnapshot> = combine(
        transactions.observeAll(),
        categories.observeAll(),
        accounts.observeAll(includeArchived = true),
        groups.observeAll(),
    ) { t, c, a, g -> AnalyticsSnapshot(Ledger(t, c, LocalDate.now(clock)), t, Lookups.of(c, a, g)) }
        .flowOn(Dispatchers.Default)
}
