package app.hisaab.domain.repository

import app.hisaab.core.model.Account
import app.hisaab.core.model.AccountBalance
import app.hisaab.core.model.Category
import app.hisaab.core.model.CategoryKind
import app.hisaab.core.model.MatchType
import app.hisaab.core.model.MerchantRule
import app.hisaab.core.model.Transaction
import app.hisaab.core.model.TxnGroup
import kotlinx.coroutines.flow.Flow
import java.time.Instant
import java.time.YearMonth

/** Outcome of inserting a transaction that may already exist (e.g. the same SMS seen twice). */
sealed interface InsertResult {
    data class Inserted(val id: Long) : InsertResult

    /** Nothing was inserted; [existingId] is the transaction it duplicates. */
    data class Duplicate(val existingId: Long, val reason: DuplicateReason) : InsertResult

    /** Inserted as UNVERIFIED because it looks like a second alert for [similarToId]. Never auto-deleted. */
    data class PossibleDuplicate(val id: Long, val similarToId: Long) : InsertResult
}

enum class DuplicateReason { UPI_REF, BANK_REF, SMS_FINGERPRINT }

interface TransactionRepository {
    /** Validates, de-duplicates and inserts. Throws InvalidTransactionException for invalid input. */
    suspend fun add(transaction: Transaction): InsertResult
    suspend fun update(transaction: Transaction)
    suspend fun delete(id: Long)
    suspend fun get(id: Long): Transaction?
    fun observe(id: Long): Flow<Transaction?>
    fun observeRecent(limit: Int): Flow<List<Transaction>>
    /** Every transaction, newest first. */
    fun observeAll(): Flow<List<Transaction>>
    /** Transactions reported in [month] (their attributed month), any status. */
    fun observeMonth(month: YearMonth): Flow<List<Transaction>>
    /** [from] inclusive, [to] exclusive. */
    fun observeBetween(from: Instant, to: Instant): Flow<List<Transaction>>
    fun observeUnverified(): Flow<List<Transaction>>
    fun observeUnverifiedCount(): Flow<Int>
    suspend fun confirm(id: Long)
    suspend fun ignore(id: Long)
}

/** The item is still referenced (transactions, subcategories) and can't be deleted. */
class InUseException(message: String) : IllegalStateException(message)
class DuplicateNameException(message: String) : IllegalArgumentException(message)

interface CategoryRepository {
    fun observeAll(): Flow<List<Category>>
    fun observe(kind: CategoryKind, includeArchived: Boolean = false): Flow<List<Category>>
    suspend fun get(id: Long): Category?
    /** Throws DuplicateNameException when a sibling with the same name (any case) exists. */
    suspend fun add(category: Category): Long
    suspend fun update(category: Category)
    suspend fun setArchived(id: Long, archived: Boolean)
    /** Moves transactions and merchant rules to [replacementId], then deletes [id]. */
    suspend fun reassignAndDelete(id: Long, replacementId: Long)
    /** Deletes an unused category. Throws InUseException if transactions or subcategories still use it. */
    suspend fun delete(id: Long)
    /** Number of transactions filed under this category. */
    suspend fun transactionCount(id: Long): Int
}

interface TxnGroupRepository {
    /** Active groups first, then archived; each by sort order and name. */
    fun observeAll(): Flow<List<TxnGroup>>
    suspend fun get(id: Long): TxnGroup?
    /** Throws DuplicateNameException when a group with the same name (any case) exists. */
    suspend fun add(group: TxnGroup): Long
    suspend fun update(group: TxnGroup)
    suspend fun setArchived(id: Long, archived: Boolean)
    /** Deletes the group; its transactions stay and become ungrouped. */
    suspend fun delete(id: Long)
    suspend fun transactionCount(id: Long): Int
}

interface AccountRepository {
    fun observeAll(includeArchived: Boolean = false): Flow<List<Account>>
    fun observeBalances(includeArchived: Boolean = false): Flow<List<AccountBalance>>
    suspend fun get(id: Long): Account?
    suspend fun findByMask(institution: String?, maskLast4: String): Account?
    suspend fun add(account: Account): Long
    suspend fun update(account: Account)
    suspend fun setArchived(id: Long, archived: Boolean)
    /** Only allowed when no transaction references the account; otherwise archive it. */
    suspend fun delete(id: Long)
}

interface MerchantRuleRepository {
    fun observeAll(): Flow<List<MerchantRule>>
    /** Best rule for this merchant, or null. Records a hit on the chosen rule. */
    suspend fun categorize(merchant: String): MerchantRule?
    /** Same as [categorize] but read-only, for suggestions while the user types. */
    suspend fun suggest(merchant: String): MerchantRule?
    /**
     * Remembers the user's choice so future transactions from this merchant get [categoryId], and moves
     * earlier transactions from the same merchant that are still uncategorised ("Other" or none) and of
     * the same kind. Returns null when nothing was learned: a channel name like "UPI payment", a pick of
     * "Other", or a rule the user wrote themselves for this merchant.
     */
    suspend fun learn(merchant: String, categoryId: Long): LearnedRule?

    /**
     * Reverses [learned]: restores the previous rule and moves the earlier transactions back, leaving any
     * that were changed again since. Does nothing if the rule has been changed to another category since.
     */
    suspend fun undoLearn(learned: LearnedRule): Boolean

    suspend fun get(id: Long): MerchantRule?

    /**
     * Saves a rule the user wrote or changed (it becomes a USER rule). Existing transactions this rule now wins
     * for get its display name, and the uncategorised ones of the same kind get its category.
     * @throws DuplicateNameException if another rule has the same pattern and match type.
     */
    suspend fun save(rule: MerchantRule): RuleApplied

    suspend fun delete(id: Long)
}

/** What [MerchantRuleRepository.save] changed in existing transactions. */
data class RuleApplied(val ruleId: Long, val renamed: Int, val recategorised: Int)

/** What one [MerchantRuleRepository.learn] changed, so it can be reported and undone. */
data class LearnedRule(
    val merchant: String,
    val categoryId: Long,
    /** The rule that changed: normally an EXACT rule on the merchant, or the user's rule that renamed it. */
    val pattern: String,
    val matchType: MatchType = MatchType.EXACT,
    /** Rule that had this pattern before, or null if the rule is new. */
    val previous: MerchantRule?,
    /** Earlier transactions that moved, with the category each had before. */
    val moved: Map<Long, Long?>,
    /** False when the rule already said this, so only earlier transactions moved. */
    val ruleChanged: Boolean,
)
