package app.hisaab.data.repository

import androidx.room.withTransaction
import app.hisaab.core.model.CategoryKind
import app.hisaab.core.model.Money
import app.hisaab.data.database.HisaabDatabase
import app.hisaab.data.database.entity.BudgetEntity
import app.hisaab.domain.budgets.Budget
import app.hisaab.domain.budgets.BudgetLevel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.time.YearMonth
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class BudgetRepository @Inject constructor(private val db: HisaabDatabase) {
    private val dao = db.budgetDao()

    fun observeAll(): Flow<List<Budget>> = dao.observeAll().map { list -> list.map { Budget(it.id, it.categoryId, Money(it.limitMinor)) } }

    /** Sets or changes the limit of [categoryId] (null for all spending). There is only ever one per category. */
    suspend fun set(categoryId: Long?, limit: Money) {
        require(limit.isPositive) { "A budget must be more than zero" }
        db.withTransaction {
            if (categoryId != null) {
                val category = requireNotNull(db.categoryDao().getById(categoryId)) { "Category $categoryId not found" }
                require(category.kind == CategoryKind.EXPENSE) { "Budgets are for expense categories" }
            }
            // The unique index doesn't cover the overall budget: SQLite treats NULLs as different.
            val existing = dao.find(categoryId)
            if (existing == null) dao.insert(BudgetEntity(categoryId = categoryId, limitMinor = limit.minor)) else dao.setLimit(existing.id, limit.minor)
        }
    }

    suspend fun remove(id: Long) = dao.delete(id)

    /** True only the first time this month that the budget reaches [level]. */
    suspend fun markAlerted(id: Long, month: YearMonth, level: BudgetLevel): Boolean = dao.markAlerted(id, month.toString(), level.pct) > 0
}
