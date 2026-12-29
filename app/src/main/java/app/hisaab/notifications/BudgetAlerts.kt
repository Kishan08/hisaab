package app.hisaab.notifications

import app.hisaab.data.preferences.UserPreferencesRepository
import app.hisaab.data.repository.BudgetRepository
import app.hisaab.di.ApplicationScope
import app.hisaab.domain.analytics.AnalyticsSource
import app.hisaab.domain.budgets.BudgetCalculator
import app.hisaab.domain.budgets.BudgetLevel
import app.hisaab.domain.budgets.BudgetStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

fun interface BudgetNotifier {
    /** [categoryName] is null for the overall budget. */
    fun budgetReached(status: BudgetStatus, categoryName: String?)

    /** Takes down the budget's notification, if it's still showing. */
    fun cancelBudget(budgetId: Long) {}
}

/** Announces each budget at 80% and at 100%, once a month each. Call after anything that can add to this month's spending. */
@Singleton
class BudgetAlerts @Inject constructor(
    private val analytics: AnalyticsSource,
    private val budgets: BudgetRepository,
    private val prefs: UserPreferencesRepository,
    private val notifier: BudgetNotifier,
    @ApplicationScope private val scope: CoroutineScope,
) {
    /**
     * With [notify] false, levels are marked as reached without a notification: after an inbox scan, a restore or a
     * new limit, the user is already looking at the result. Going straight past both levels announces only the higher.
     */
    suspend fun check(notify: Boolean = true) {
        val all = budgets.observeAll().first().ifEmpty { return }
        val snap = analytics.snapshots.first()
        val announce = notify && prefs.general.first().budgetAlerts
        BudgetCalculator.statuses(snap.ledger, all).filter { it.level != BudgetLevel.ON_TRACK }.forEach { s ->
            val isNew = budgets.markAlerted(s.budget.id, snap.ledger.currentMonth, s.level)
            if (isNew && announce) notifier.budgetReached(s, s.budget.categoryId?.let(snap::name))
        }
    }

    /** Call when a limit is changed or removed: what was announced no longer applies. */
    fun clear(budgetId: Long) = notifier.cancelBudget(budgetId)

    /** For screens: the check finishes even if the screen closes straight after saving. */
    fun checkSoon() {
        scope.launch { check() }
    }
}
