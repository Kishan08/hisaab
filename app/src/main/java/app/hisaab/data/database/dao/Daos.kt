package app.hisaab.data.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction as RoomTransaction
import androidx.room.Update
import app.hisaab.core.model.BillLineKind
import app.hisaab.core.model.CategoryKind
import app.hisaab.core.model.MatchType
import app.hisaab.core.model.PaymentMethod
import app.hisaab.core.model.SmsParseResult
import app.hisaab.core.model.TxnStatus
import app.hisaab.core.model.TxnType
import app.hisaab.data.database.entity.AccountEntity
import app.hisaab.data.database.entity.CategoryEntity
import app.hisaab.data.database.entity.MerchantRuleEntity
import app.hisaab.data.database.entity.MonthlyReportEntity
import app.hisaab.data.database.entity.ParserRuleEntity
import app.hisaab.data.database.entity.ReminderStateEntity
import app.hisaab.data.database.entity.SmsLogEntity
import app.hisaab.data.database.entity.TransactionEntity
import app.hisaab.data.database.entity.TransactionLineEntity
import app.hisaab.data.database.entity.TransactionWithLines
import app.hisaab.data.database.entity.TxnGroupEntity
import kotlinx.coroutines.flow.Flow

/** A transaction's merchant and category, for applying a rule the user saved. */
data class MerchantCategoryRow(
    val id: Long,
    val merchant: String,
    @androidx.room.ColumnInfo(name = "category_id") val categoryId: Long?,
)

/** The parts of a confirmed transaction the entry screen learns from. */
data class PastEntryRow(
    val type: TxnType,
    val merchant: String?,
    @androidx.room.ColumnInfo(name = "category_id") val categoryId: Long?,
    @androidx.room.ColumnInfo(name = "parent_id") val parentCategoryId: Long?,
    @androidx.room.ColumnInfo(name = "payment_method") val paymentMethod: PaymentMethod,
    @androidx.room.ColumnInfo(name = "account_id") val accountId: Long?,
    @androidx.room.ColumnInfo(name = "payment_known") val paymentKnown: Boolean,
)

/** One line of a past bill. A null category means it followed the bill's own. */
data class PastLineRow(
    val merchant: String?,
    val kind: BillLineKind,
    val name: String,
    @androidx.room.ColumnInfo(name = "category_id") val categoryId: Long?,
)

@Dao
interface TransactionDao {
    /** Latest confirmed transactions, newest first. See PastEntry.paymentKnown for the last column. */
    @Query(
        """SELECT t.type, t.merchant, t.category_id, c.parent_id, t.payment_method, t.account_id,
             NOT (COALESCE(a.is_archived, 0) OR t.source = 'RECURRING' OR (t.source = 'SMS' AND t.payment_method = 'OTHER')) AS payment_known
           FROM transactions t
           LEFT JOIN categories c ON c.id = t.category_id
           LEFT JOIN accounts a ON a.id = t.account_id
           WHERE t.status = 'VERIFIED' AND t.type IN ('EXPENSE', 'INCOME', 'REFUND')
           ORDER BY t.occurred_at DESC, t.id DESC LIMIT :limit""",
    )
    suspend fun pastEntries(limit: Int): List<PastEntryRow>

    /** Every transaction with a merchant, for applying a rule the user just saved. */
    @Query("SELECT id, merchant, category_id FROM transactions WHERE merchant IS NOT NULL")
    suspend fun allWithMerchant(): List<MerchantCategoryRow>

    @Query("SELECT id FROM transactions WHERE id IN (:ids) AND type IN (:types) AND (category_id IS NULL OR category_id = :fallback)")
    suspend fun filterUncategorised(ids: List<Long>, types: List<TxnType>, fallback: Long): List<Long>

    @Query("UPDATE transactions SET merchant = :merchant, updated_at = :now WHERE id IN (:ids) AND merchant != :merchant")
    suspend fun rename(ids: List<Long>, merchant: String, now: Long): Int

    /** Moves [ids] to [to] only where they are still in [from] (either may be null), so later edits stand. */
    @Query("UPDATE transactions SET category_id = :to, updated_at = :now WHERE id IN (:ids) AND category_id IS :from")
    suspend fun moveCategory(ids: List<Long>, from: Long?, to: Long?, now: Long): Int

    // --- bill lines ---

    /** Lines of the latest confirmed bills, newest first, for learning the category of an item. */
    @Query(
        """SELECT t.merchant, l.kind, l.name, l.category_id
           FROM transaction_lines l JOIN transactions t ON t.id = l.transaction_id
           WHERE t.status = 'VERIFIED' ORDER BY t.occurred_at DESC, t.id DESC, l.position LIMIT :limit""",
    )
    suspend fun pastLines(limit: Int): List<PastLineRow>

    @Query("SELECT * FROM transaction_lines WHERE transaction_id = :id ORDER BY position")
    suspend fun linesOf(id: Long): List<TransactionLineEntity>

    @Insert
    suspend fun insertLines(lines: List<TransactionLineEntity>)

    @Query("DELETE FROM transaction_lines WHERE transaction_id = :id")
    suspend fun deleteLines(id: Long)

    @Query("UPDATE transaction_lines SET transaction_id = :toId WHERE transaction_id = :fromId")
    suspend fun moveLines(fromId: Long, toId: Long)

    @Insert
    suspend fun insert(entity: TransactionEntity): Long

    @Update
    suspend fun update(entity: TransactionEntity): Int

    @Query("DELETE FROM transactions WHERE id = :id")
    suspend fun delete(id: Long): Int

    @Query("SELECT * FROM transactions WHERE id = :id")
    suspend fun getById(id: Long): TransactionEntity?

    @RoomTransaction
    @Query("SELECT * FROM transactions WHERE id = :id")
    fun observeById(id: Long): Flow<TransactionWithLines?>

    @RoomTransaction
    @Query("SELECT * FROM transactions ORDER BY occurred_at DESC, id DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<TransactionWithLines>>

    @RoomTransaction
    @Query("SELECT * FROM transactions WHERE occurred_at >= :fromMillis AND occurred_at < :toMillis ORDER BY occurred_at DESC, id DESC")
    fun observeBetween(fromMillis: Long, toMillis: Long): Flow<List<TransactionWithLines>>

    @RoomTransaction
    @Query("SELECT * FROM transactions WHERE status = :status ORDER BY occurred_at DESC, id DESC")
    fun observeByStatus(status: TxnStatus): Flow<List<TransactionWithLines>>

    @Query("SELECT COUNT(*) FROM transactions WHERE status = :status")
    fun observeCountByStatus(status: TxnStatus): Flow<Int>

    @Query("UPDATE transactions SET status = :status, updated_at = :now WHERE id = :id")
    suspend fun setStatus(id: Long, status: TxnStatus, now: Long): Int

    /** Whether any confirmed income is booked in [month] ("yyyy-MM"). Drives the income reminder. */
    @Query("SELECT EXISTS(SELECT 1 FROM transactions WHERE type = 'INCOME' AND status = 'VERIFIED' AND attributed_month = :month)")
    fun observeHasIncome(month: String): Flow<Boolean>

    @Query("SELECT EXISTS(SELECT 1 FROM transactions WHERE type = 'INCOME' AND status = 'VERIFIED' AND attributed_month = :month)")
    suspend fun hasIncome(month: String): Boolean

    // --- dedupe lookups ---

    @Query("SELECT * FROM transactions WHERE upi_ref = :ref AND type = :type LIMIT 1")
    suspend fun findByUpiRef(ref: String, type: TxnType): TransactionEntity?

    @Query("SELECT * FROM transactions WHERE bank_ref = :ref AND account_id IS :accountId AND type = :type LIMIT 1")
    suspend fun findByBankRef(ref: String, accountId: Long?, type: TxnType): TransactionEntity?

    @Query("SELECT * FROM transactions WHERE sms_fingerprint = :fingerprint LIMIT 1")
    suspend fun findByFingerprint(fingerprint: String): TransactionEntity?

    /** The bank SMS already held for the user because it disagrees with [existingId]. */
    @Query(
        """SELECT * FROM transactions
           WHERE duplicate_of_id = :existingId AND status = 'UNVERIFIED' AND source = 'SMS' AND type = :type
             AND amount_minor = :amountMinor AND currency = :currency LIMIT 1""",
    )
    suspend fun findHeldFor(existingId: Long, type: TxnType, amountMinor: Long, currency: String): TransactionEntity?

    /** Same amount, account and type from SMS within a time window: a likely double alert (UPI + bank SMS). */
    @Query(
        """SELECT * FROM transactions
           WHERE source = 'SMS' AND type = :type AND amount_minor = :amountMinor AND account_id = :accountId
             AND occurred_at BETWEEN :fromMillis AND :toMillis
           ORDER BY ABS(occurred_at - :centerMillis) LIMIT 1""",
    )
    suspend fun findNearSmsTwin(
        type: TxnType,
        amountMinor: Long,
        accountId: Long,
        fromMillis: Long,
        toMillis: Long,
        centerMillis: Long,
    ): TransactionEntity?

    /**
     * The other half of a transfer between the user's own accounts: an SMS row of [type] with the same amount
     * on a different account, close in time, not already a transfer. Rows the user ignored or edited are theirs:
     * pairing must not overwrite their choices.
     */
    @Query(
        """SELECT * FROM transactions
           WHERE source = 'SMS' AND type = :type AND amount_minor = :amountMinor
             AND account_id IS NOT NULL AND account_id != :accountId AND to_account_id IS NULL
             AND occurred_at BETWEEN :fromMillis AND :toMillis
             AND status != 'IGNORED' AND updated_at = created_at
           ORDER BY ABS(occurred_at - :centerMillis) LIMIT 1""",
    )
    suspend fun findTransferCounterpart(type: TxnType, amountMinor: Long, accountId: Long, fromMillis: Long, toMillis: Long, centerMillis: Long): TransactionEntity?

    /** The debit a reversal SMS refers to: same UPI ref, or same account and amount within the window. */
    @Query(
        """SELECT * FROM transactions
           WHERE type = 'EXPENSE' AND ((:upiRef IS NOT NULL AND upi_ref = :upiRef)
             OR (:upiRef IS NULL AND account_id IS :accountId AND amount_minor = :amountMinor AND occurred_at BETWEEN :fromMillis AND :toMillis))
           ORDER BY occurred_at DESC LIMIT 1""",
    )
    suspend fun findReversedDebit(upiRef: String?, accountId: Long?, amountMinor: Long, fromMillis: Long, toMillis: Long): TransactionEntity?

    @RoomTransaction
    @Query("SELECT * FROM transactions ORDER BY occurred_at DESC, id DESC")
    fun observeAll(): Flow<List<TransactionWithLines>>

    /** [month] is "yyyy-MM": the month the amount is reported in, which can differ from when it happened. */
    @RoomTransaction
    @Query("SELECT * FROM transactions WHERE attributed_month = :month ORDER BY occurred_at DESC, id DESC")
    fun observeByAttributedMonth(month: String): Flow<List<TransactionWithLines>>

    // --- category maintenance ---

    /** Transactions filed under a category, wholly or for some of their items. */
    @Query(
        """SELECT COUNT(*) FROM transactions t WHERE t.category_id = :categoryId
           OR EXISTS (SELECT 1 FROM transaction_lines l WHERE l.transaction_id = t.id AND l.category_id = :categoryId)""",
    )
    suspend fun countForCategory(categoryId: Long): Int

    @Query("UPDATE transactions SET category_id = :toId, updated_at = :now WHERE category_id = :fromId")
    suspend fun reassignCategory(fromId: Long, toId: Long, now: Long): Int

    @Query("UPDATE transaction_lines SET category_id = :toId WHERE category_id = :fromId")
    suspend fun reassignLineCategory(fromId: Long, toId: Long)

    @Query("SELECT COUNT(*) FROM transactions WHERE account_id = :accountId OR to_account_id = :accountId")
    suspend fun countForAccount(accountId: Long): Int
}

@Dao
interface CategoryDao {
    @Insert
    suspend fun insert(entity: CategoryEntity): Long

    @Update
    suspend fun update(entity: CategoryEntity): Int

    @Query("DELETE FROM categories WHERE id = :id")
    suspend fun delete(id: Long): Int

    @Query("SELECT * FROM categories WHERE id = :id")
    suspend fun getById(id: Long): CategoryEntity?

    @Query("SELECT * FROM categories ORDER BY kind, sort_order, name")
    fun observeAll(): Flow<List<CategoryEntity>>

    @Query(
        """SELECT * FROM categories WHERE kind = :kind AND (:includeArchived OR is_archived = 0)
           ORDER BY sort_order, name""",
    )
    fun observeByKind(kind: CategoryKind, includeArchived: Boolean): Flow<List<CategoryEntity>>

    /** Case-insensitive (name column is NOCASE). `IS` also matches NULL parents, which a UNIQUE index can't. */
    @Query("SELECT COUNT(*) FROM categories WHERE name = :name AND kind = :kind AND parent_id IS :parentId AND id != :excludeId")
    suspend fun countWithName(name: String, kind: CategoryKind, parentId: Long?, excludeId: Long): Int

    @Query("SELECT COUNT(*) FROM categories WHERE parent_id = :id")
    suspend fun countChildren(id: Long): Int

    @Query("SELECT COALESCE(MAX(sort_order), 0) FROM categories WHERE kind = :kind")
    suspend fun maxSortOrder(kind: CategoryKind): Int

    @Query("SELECT COUNT(*) FROM categories")
    suspend fun count(): Int
}

data class AccountBalanceRow(val accountId: Long, val balanceMinor: Long)

@Dao
interface AccountDao {
    @Insert
    suspend fun insert(entity: AccountEntity): Long

    @Update
    suspend fun update(entity: AccountEntity): Int

    @Query("DELETE FROM accounts WHERE id = :id")
    suspend fun delete(id: Long): Int

    @Query("SELECT * FROM accounts WHERE id = :id")
    suspend fun getById(id: Long): AccountEntity?

    @Query("SELECT * FROM accounts WHERE (:includeArchived OR is_archived = 0) ORDER BY is_archived, name")
    fun observeAll(includeArchived: Boolean): Flow<List<AccountEntity>>

    @Query("SELECT * FROM accounts WHERE institution IS :institution AND mask_last4 = :mask LIMIT 1")
    suspend fun findByMask(institution: String?, mask: String): AccountEntity?

    /**
     * Balance = opening balance + credits − debits, counting VERIFIED transactions on or after the opening date.
     * Credits: INCOME and REFUND into the account, TRANSFER in. Debits: EXPENSE, TRANSFER out. EXCLUDED never counts.
     */
    @Query(
        """SELECT a.id AS accountId,
             a.opening_balance_minor + COALESCE((
               SELECT SUM(CASE
                   WHEN t.type IN ('INCOME', 'REFUND') AND t.account_id = a.id THEN t.amount_minor
                   WHEN t.type = 'EXPENSE' AND t.account_id = a.id THEN -t.amount_minor
                   WHEN t.type = 'TRANSFER' AND t.to_account_id = a.id THEN t.amount_minor
                   WHEN t.type = 'TRANSFER' AND t.account_id = a.id THEN -t.amount_minor
                   ELSE 0 END)
               FROM transactions t
               WHERE t.status = 'VERIFIED'
                 AND (t.account_id = a.id OR t.to_account_id = a.id)
                 AND (a.opening_balance_date IS NULL OR t.occurred_at >= a.opening_balance_date)
             ), 0) AS balanceMinor
           FROM accounts a
           WHERE (:includeArchived OR a.is_archived = 0)""",
    )
    fun observeBalances(includeArchived: Boolean): Flow<List<AccountBalanceRow>>
}

@Dao
interface MerchantRuleDao {
    @Insert
    suspend fun insert(entity: MerchantRuleEntity): Long

    @Update
    suspend fun update(entity: MerchantRuleEntity): Int

    @Query("SELECT * FROM merchant_rules WHERE id = :id")
    suspend fun getById(id: Long): MerchantRuleEntity?

    @Query("DELETE FROM merchant_rules WHERE id = :id")
    suspend fun delete(id: Long): Int

    @Query("SELECT * FROM merchant_rules")
    suspend fun getAll(): List<MerchantRuleEntity>

    @Query("SELECT * FROM merchant_rules ORDER BY origin, pattern")
    fun observeAll(): Flow<List<MerchantRuleEntity>>

    @Query("SELECT * FROM merchant_rules WHERE pattern = :pattern AND match_type = :matchType LIMIT 1")
    suspend fun find(pattern: String, matchType: MatchType): MerchantRuleEntity?

    @Query("UPDATE merchant_rules SET hit_count = hit_count + 1, updated_at = :now WHERE id = :id")
    suspend fun incrementHit(id: Long, now: Long)

    @Query("UPDATE merchant_rules SET category_id = :toId, updated_at = :now WHERE category_id = :fromId")
    suspend fun reassignCategory(fromId: Long, toId: Long, now: Long): Int

    @Query("SELECT COUNT(*) FROM merchant_rules")
    suspend fun count(): Int
}

@Dao
interface SmsLogDao {
    /** Returns -1 when the fingerprint was already logged. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(entity: SmsLogEntity): Long

    @Query("SELECT EXISTS(SELECT 1 FROM sms_log WHERE fingerprint = :fingerprint)")
    suspend fun exists(fingerprint: String): Boolean

    @Query("UPDATE sms_log SET parse_result = :result, template_id = :templateId WHERE fingerprint = :fingerprint")
    suspend fun setResult(fingerprint: String, result: SmsParseResult, templateId: String?)

    @Query("SELECT COUNT(*) FROM sms_log WHERE parse_result = :result")
    fun observeCount(result: SmsParseResult): Flow<Int>

    @Query("SELECT * FROM sms_log WHERE fingerprint = :fingerprint LIMIT 1")
    suspend fun find(fingerprint: String): SmsLogEntity?

    @Query("SELECT * FROM sms_log WHERE id = :id")
    suspend fun getById(id: Long): SmsLogEntity?

    /** Fills in text for a row logged before text was kept. Never overwrites existing text. */
    @Query("UPDATE sms_log SET body = :body, reject_reason = COALESCE(reject_reason, :rejectReason) WHERE fingerprint = :fingerprint AND body IS NULL")
    suspend fun fillBody(fingerprint: String, body: String, rejectReason: String?): Int

    /** Stored messages, newest first. [results] empty means all. */
    @Query(
        """SELECT * FROM sms_log WHERE body IS NOT NULL
           AND (:allResults OR parse_result IN (:results))
           AND (:query = '' OR body LIKE '%' || :query || '%' OR sender LIKE '%' || :query || '%')
           ORDER BY received_at DESC LIMIT :limit""",
    )
    fun observeStored(allResults: Boolean, results: List<SmsParseResult>, query: String, limit: Int): Flow<List<SmsLogEntity>>

    @Query("SELECT * FROM sms_log WHERE body IS NOT NULL ORDER BY received_at")
    suspend fun allStored(): List<SmsLogEntity>

    @Query("SELECT COUNT(*) FROM sms_log WHERE body IS NOT NULL")
    fun observeStoredCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM sms_log WHERE body IS NULL AND parse_result != 'NOT_FINANCIAL'")
    suspend fun countMissingBodies(): Int

    /** Forgets message text but keeps the fingerprints, so the same messages aren't processed twice. */
    @Query("UPDATE sms_log SET body = NULL WHERE body IS NOT NULL")
    suspend fun clearBodies(): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(entities: List<SmsLogEntity>): List<Long>
}

@Dao
interface ParserRuleDao {
    @Insert
    suspend fun insert(entity: ParserRuleEntity): Long

    @Update
    suspend fun update(entity: ParserRuleEntity): Int

    @Query("DELETE FROM parser_rules WHERE id = :id")
    suspend fun delete(id: Long): Int

    @Query("SELECT * FROM parser_rules WHERE id = :id")
    suspend fun getById(id: Long): ParserRuleEntity?

    @Query("SELECT * FROM parser_rules ORDER BY name COLLATE NOCASE")
    fun observeAll(): Flow<List<ParserRuleEntity>>

    @Query("SELECT * FROM parser_rules WHERE enabled = 1 ORDER BY id")
    suspend fun getEnabled(): List<ParserRuleEntity>
}

@Dao
interface ReportDao {
    @Insert
    suspend fun insert(report: MonthlyReportEntity): Long

    @Query("UPDATE monthly_reports SET is_current = 0 WHERE year_month = :month")
    suspend fun clearCurrent(month: String)

    @Query("SELECT COALESCE(MAX(revision), 0) FROM monthly_reports WHERE year_month = :month")
    suspend fun latestRevision(month: String): Int

    @Query("SELECT * FROM monthly_reports WHERE year_month = :month AND is_current = 1 LIMIT 1")
    suspend fun current(month: String): MonthlyReportEntity?

    /** The current revision of every month, newest month first. */
    @Query("SELECT * FROM monthly_reports WHERE is_current = 1 ORDER BY year_month DESC")
    fun observeCurrent(): Flow<List<MonthlyReportEntity>>

    /** Every revision of [month], newest first. */
    @Query("SELECT * FROM monthly_reports WHERE year_month = :month ORDER BY revision DESC")
    fun observeRevisions(month: String): Flow<List<MonthlyReportEntity>>
}

@Dao
interface ReminderDao {
    @Query("SELECT * FROM reminder_state WHERE year_month = :month")
    suspend fun get(month: String): ReminderStateEntity?

    @Query("SELECT * FROM reminder_state WHERE year_month = :month")
    fun observe(month: String): Flow<ReminderStateEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(state: ReminderStateEntity)
}

/** Whole-table reads and plain inserts for backup and restore. */
@Dao
interface BackupDao {
    @Query("SELECT * FROM accounts ORDER BY id") suspend fun accounts(): List<AccountEntity>
    @Query("SELECT * FROM categories ORDER BY id") suspend fun categories(): List<CategoryEntity>
    @Query("SELECT * FROM transactions ORDER BY id") suspend fun transactions(): List<TransactionEntity>
    @Query("SELECT * FROM transaction_lines ORDER BY transaction_id, position") suspend fun lines(): List<TransactionLineEntity>
    @Query("SELECT * FROM merchant_rules ORDER BY id") suspend fun merchantRules(): List<MerchantRuleEntity>
    @Query("SELECT * FROM parser_rules ORDER BY id") suspend fun parserRules(): List<ParserRuleEntity>
    @Query("SELECT * FROM monthly_reports ORDER BY year_month, revision") suspend fun reports(): List<MonthlyReportEntity>
    @Query("SELECT * FROM reminder_state ORDER BY year_month") suspend fun reminders(): List<ReminderStateEntity>
    @Query("SELECT * FROM txn_groups ORDER BY id") suspend fun groups(): List<TxnGroupEntity>

    @Insert suspend fun insertAccount(e: AccountEntity): Long
    @Insert suspend fun insertCategory(e: CategoryEntity): Long
    @Insert suspend fun insertTransaction(e: TransactionEntity): Long
    @Insert suspend fun insertMerchantRule(e: MerchantRuleEntity): Long
    @Insert suspend fun insertParserRule(e: ParserRuleEntity): Long
    @Insert suspend fun insertReport(e: MonthlyReportEntity): Long
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertReminder(e: ReminderStateEntity): Long
    @Insert suspend fun insertGroup(e: TxnGroupEntity): Long
    @Query("SELECT * FROM txn_groups WHERE name = :name LIMIT 1") suspend fun groupByName(name: String): TxnGroupEntity?

    @Query("UPDATE transactions SET linked_txn_id = :linked WHERE id = :id") suspend fun setLinked(id: Long, linked: Long)
}

@Dao
interface TxnGroupDao {
    @Insert
    suspend fun insert(entity: TxnGroupEntity): Long

    @Update
    suspend fun update(entity: TxnGroupEntity): Int

    /** Member transactions become ungrouped (ON DELETE SET NULL). */
    @Query("DELETE FROM txn_groups WHERE id = :id")
    suspend fun delete(id: Long): Int

    @Query("SELECT * FROM txn_groups WHERE id = :id")
    suspend fun getById(id: Long): TxnGroupEntity?

    @Query("SELECT * FROM txn_groups ORDER BY is_archived, sort_order, name")
    fun observeAll(): Flow<List<TxnGroupEntity>>

    /** Case-insensitive (the column is NOCASE). */
    @Query("SELECT COUNT(*) FROM txn_groups WHERE name = :name AND id != :exceptId")
    suspend fun countByName(name: String, exceptId: Long): Int

    @Query("SELECT COALESCE(MAX(sort_order), 0) FROM txn_groups")
    suspend fun maxSortOrder(): Int

    @Query("SELECT COUNT(*) FROM transactions WHERE group_id = :groupId")
    suspend fun transactionCount(groupId: Long): Int
}
