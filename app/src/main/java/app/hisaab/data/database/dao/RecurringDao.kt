package app.hisaab.data.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import app.hisaab.core.model.TxnType
import app.hisaab.data.database.entity.RecurringAmountEntity
import app.hisaab.data.database.entity.RecurringRuleEntity
import app.hisaab.data.database.entity.TransactionEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface RecurringDao {
    @Query("SELECT * FROM recurring_rules ORDER BY is_paused, type, name COLLATE NOCASE")
    fun observeRules(): Flow<List<RecurringRuleEntity>>

    @Query("SELECT * FROM recurring_amounts ORDER BY rule_id, from_month")
    fun observeAmounts(): Flow<List<RecurringAmountEntity>>

    @Query("SELECT * FROM recurring_rules")
    suspend fun allRules(): List<RecurringRuleEntity>

    @Query("SELECT * FROM recurring_amounts ORDER BY rule_id, from_month")
    suspend fun allAmounts(): List<RecurringAmountEntity>

    @Query("SELECT * FROM recurring_rules WHERE id = :id")
    suspend fun getRule(id: Long): RecurringRuleEntity?

    @Query("SELECT * FROM recurring_amounts WHERE rule_id = :ruleId ORDER BY from_month")
    suspend fun amountsFor(ruleId: Long): List<RecurringAmountEntity>

    @Insert
    suspend fun insertRule(entity: RecurringRuleEntity): Long

    @Update
    suspend fun updateRule(entity: RecurringRuleEntity): Int

    @Query("DELETE FROM recurring_rules WHERE id = :id")
    suspend fun deleteRule(id: Long): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAmount(entity: RecurringAmountEntity): Long

    /** Drops changes starting at or after [fromMonth] ("yyyy-MM"), so a newer change replaces them. */
    @Query("DELETE FROM recurring_amounts WHERE rule_id = :ruleId AND from_month >= :fromMonth")
    suspend fun deleteAmountsFrom(ruleId: Long, fromMonth: String): Int

    @Query("SELECT COUNT(*) FROM recurring_rules WHERE category_id = :categoryId")
    suspend fun countForCategory(categoryId: Long): Int

    @Query("UPDATE recurring_rules SET category_id = :toId, updated_at = :now WHERE category_id = :fromId")
    suspend fun reassignCategory(fromId: Long, toId: Long, now: Long): Int

    // --- logged entries ---

    @Query("SELECT * FROM transactions WHERE recurring_rule_id = :ruleId AND recurring_month = :month")
    suspend fun entryFor(ruleId: Long, month: String): TransactionEntity?

    /** An auto-logged row a new bank SMS may repeat: same type, a near amount and time, not already paired. */
    @Query(
        """SELECT * FROM transactions t
           WHERE t.recurring_rule_id IS NOT NULL AND t.type = :type AND t.amount_minor BETWEEN :amountMin AND :amountMax
             AND t.occurred_at BETWEEN :fromMillis AND :toMillis AND t.status != 'IGNORED' AND t.duplicate_of_id IS NULL
             AND NOT EXISTS (SELECT 1 FROM transactions d WHERE d.duplicate_of_id = t.id)
           ORDER BY ABS(t.occurred_at - :centerMillis) LIMIT 1""",
    )
    suspend fun findLoggedTwin(type: TxnType, amountMin: Long, amountMax: Long, fromMillis: Long, toMillis: Long, centerMillis: Long): TransactionEntity?

    /** A bank SMS row an entry about to be logged may repeat (the SMS came first). */
    @Query(
        """SELECT * FROM transactions t
           WHERE t.source = 'SMS' AND t.recurring_rule_id IS NULL AND t.type = :type AND t.amount_minor BETWEEN :amountMin AND :amountMax
             AND t.occurred_at BETWEEN :fromMillis AND :toMillis AND t.status != 'IGNORED' AND t.duplicate_of_id IS NULL
             AND NOT EXISTS (SELECT 1 FROM transactions d WHERE d.duplicate_of_id = t.id)
           ORDER BY ABS(t.occurred_at - :centerMillis) LIMIT 1""",
    )
    suspend fun findSmsTwin(type: TxnType, amountMin: Long, amountMax: Long, fromMillis: Long, toMillis: Long, centerMillis: Long): TransactionEntity?
}
