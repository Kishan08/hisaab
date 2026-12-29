package app.hisaab.data.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import app.hisaab.data.database.entity.BudgetEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface BudgetDao {
    @Query("SELECT * FROM budgets ORDER BY id")
    fun observeAll(): Flow<List<BudgetEntity>>

    @Query("SELECT * FROM budgets ORDER BY id")
    suspend fun all(): List<BudgetEntity>

    /** IS also matches the overall budget, whose category is NULL. */
    @Query("SELECT * FROM budgets WHERE category_id IS :categoryId LIMIT 1")
    suspend fun find(categoryId: Long?): BudgetEntity?

    @Insert
    suspend fun insert(entity: BudgetEntity): Long

    /** A new limit starts afresh: levels already announced for the old one no longer apply. */
    @Query("UPDATE budgets SET limit_minor = :limitMinor, alert_month = NULL, alert_level = 0 WHERE id = :id")
    suspend fun setLimit(id: Long, limitMinor: Long)

    @Query("DELETE FROM budgets WHERE id = :id")
    suspend fun delete(id: Long)

    /** Returns 1 only the first time [level] (or a higher one) is reached in [month], so two checks can't both announce it. */
    @Query(
        """UPDATE budgets SET alert_month = :month, alert_level = :level
           WHERE id = :id AND (alert_month IS NULL OR alert_month != :month OR alert_level < :level)""",
    )
    suspend fun markAlerted(id: Long, month: String, level: Int): Int
}
