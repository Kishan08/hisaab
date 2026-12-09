package app.hisaab.data.repository

import android.database.sqlite.SQLiteConstraintException
import androidx.room.withTransaction
import app.hisaab.core.model.Account
import app.hisaab.core.model.AccountBalance
import app.hisaab.core.model.Category
import app.hisaab.core.model.CategoryKind
import app.hisaab.core.model.InvalidTransactionException
import app.hisaab.core.model.MatchType
import app.hisaab.core.model.MerchantRule
import app.hisaab.core.model.Money
import app.hisaab.core.model.RuleOrigin
import app.hisaab.core.model.Transaction
import app.hisaab.core.model.TxnGroup
import app.hisaab.core.model.TxnSource
import app.hisaab.core.model.TxnStatus
import app.hisaab.core.model.TxnType
import app.hisaab.core.model.TxnValidationError
import app.hisaab.core.model.requiredCategoryKind
import app.hisaab.core.model.validate
import app.hisaab.data.database.DefaultSeed
import app.hisaab.data.database.HisaabDatabase
import app.hisaab.data.database.entity.MerchantRuleEntity
import app.hisaab.data.database.toEntity
import app.hisaab.data.database.toModel
import app.hisaab.domain.merchant.MerchantNormalizer
import app.hisaab.domain.merchant.MerchantRuleMatcher
import app.hisaab.domain.repository.AccountRepository
import app.hisaab.domain.repository.InUseException
import app.hisaab.domain.repository.CategoryRepository
import app.hisaab.domain.repository.DuplicateNameException
import app.hisaab.domain.repository.DuplicateReason
import app.hisaab.domain.repository.InsertResult
import app.hisaab.domain.repository.LearnedRule
import app.hisaab.domain.repository.RuleApplied
import app.hisaab.domain.repository.MerchantRuleRepository
import app.hisaab.domain.repository.TransactionRepository
import app.hisaab.domain.repository.TxnGroupRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.YearMonth
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class RoomTransactionRepository @Inject constructor(
    private val db: HisaabDatabase,
    private val clock: Clock,
) : TransactionRepository {

    private val dao = db.transactionDao()
    private val categoryDao = db.categoryDao()

    override suspend fun add(transaction: Transaction): InsertResult = db.withTransaction {
        checkValid(transaction)
        val t = transaction
        findExact(t)?.let { return@withTransaction it }

        val now = clock.instant()
        // Two SMS for one payment (e.g. UPI app alert + bank alert) with no shared reference.
        val twin = if (t.source == TxnSource.SMS && t.accountId != null) {
            val center = t.occurredAt.toEpochMilli()
            dao.findNearSmsTwin(
                type = t.type,
                amountMinor = t.amount.minor,
                accountId = t.accountId,
                fromMillis = center - SMS_TWIN_WINDOW.toMillis(),
                toMillis = center + SMS_TWIN_WINDOW.toMillis(),
                centerMillis = center,
            )
        } else {
            null
        }
        val toInsert = t.copy(
            id = 0,
            status = if (twin != null) TxnStatus.UNVERIFIED else t.status,
            createdAt = now,
            updatedAt = now,
        )
        val id = try {
            dao.insert(toInsert.toEntity())
        } catch (e: SQLiteConstraintException) {
            // A unique index caught a duplicate the lookups missed. Re-check to report which one.
            return@withTransaction findExact(t) ?: throw e
        }
        if (twin != null) InsertResult.PossibleDuplicate(id, twin.id) else InsertResult.Inserted(id)
    }

    private suspend fun findExact(t: Transaction): InsertResult.Duplicate? {
        t.upiRef?.trim()?.takeIf { it.isNotEmpty() }?.let { ref ->
            dao.findByUpiRef(ref, t.type)?.let { return InsertResult.Duplicate(it.id, DuplicateReason.UPI_REF) }
        }
        t.bankRef?.trim()?.takeIf { it.isNotEmpty() }?.let { ref ->
            dao.findByBankRef(ref, t.accountId, t.type)?.let { return InsertResult.Duplicate(it.id, DuplicateReason.BANK_REF) }
        }
        t.smsFingerprint?.let { fp ->
            dao.findByFingerprint(fp)?.let { return InsertResult.Duplicate(it.id, DuplicateReason.SMS_FINGERPRINT) }
        }
        return null
    }

    private suspend fun checkValid(t: Transaction) {
        val errors = t.validate().toMutableList()
        val requiredKind = t.type.requiredCategoryKind()
        if (t.categoryId != null) {
            val category = categoryDao.getById(t.categoryId)
            when {
                category == null -> errors += TxnValidationError.CATEGORY_NOT_FOUND
                requiredKind != null && category.kind != requiredKind -> errors += TxnValidationError.CATEGORY_KIND_MISMATCH
            }
        }
        if (t.groupId != null && db.txnGroupDao().getById(t.groupId) == null) {
            errors += TxnValidationError.GROUP_NOT_FOUND
        }
        if (errors.isNotEmpty()) throw InvalidTransactionException(errors)
    }

    override suspend fun update(transaction: Transaction) {
        db.withTransaction {
            checkValid(transaction)
            val existing = requireNotNull(dao.getById(transaction.id)) { "Transaction ${transaction.id} not found" }
            dao.update(
                transaction.copy(
                    createdAt = Instant.ofEpochMilli(existing.createdAt),
                    updatedAt = clock.instant(),
                ).toEntity(),
            )
        }
    }

    override suspend fun delete(id: Long) {
        dao.delete(id)
    }

    override suspend fun get(id: Long) = dao.getById(id)?.toModel()

    override fun observe(id: Long) = dao.observeById(id).map { it?.toModel() }

    override fun observeRecent(limit: Int) = dao.observeRecent(limit).map { list -> list.map { it.toModel() } }

    override fun observeAll() = dao.observeAll().map { list -> list.map { it.toModel() } }

    override fun observeMonth(month: YearMonth) =
        dao.observeByAttributedMonth(month.toString()).map { list -> list.map { it.toModel() } }

    override fun observeBetween(from: Instant, to: Instant) =
        dao.observeBetween(from.toEpochMilli(), to.toEpochMilli()).map { list -> list.map { it.toModel() } }

    override fun observeUnverified() =
        dao.observeByStatus(TxnStatus.UNVERIFIED).map { list -> list.map { it.toModel() } }

    override fun observeUnverifiedCount() = dao.observeCountByStatus(TxnStatus.UNVERIFIED)

    override suspend fun confirm(id: Long) {
        dao.setStatus(id, TxnStatus.VERIFIED, clock.millis())
    }

    override suspend fun ignore(id: Long) {
        dao.setStatus(id, TxnStatus.IGNORED, clock.millis())
    }

    companion object {
        val SMS_TWIN_WINDOW: Duration = Duration.ofMinutes(2)
    }
}

@Singleton
class RoomTxnGroupRepository @Inject constructor(
    private val db: HisaabDatabase,
    private val clock: Clock,
) : TxnGroupRepository {

    private val dao = db.txnGroupDao()

    override fun observeAll() = dao.observeAll().map { list -> list.map { it.toModel() } }

    override suspend fun get(id: Long) = dao.getById(id)?.toModel()

    override suspend fun add(group: TxnGroup): Long = db.withTransaction {
        val name = cleanName(group.name, exceptId = 0)
        val sort = dao.maxSortOrder() + 1
        dao.insert(group.copy(id = 0, name = name, sortOrder = sort, createdAt = clock.instant()).toEntity())
    }

    override suspend fun update(group: TxnGroup) {
        db.withTransaction {
            val existing = requireNotNull(dao.getById(group.id)) { "Group ${group.id} not found" }
            val name = cleanName(group.name, exceptId = group.id)
            dao.update(group.copy(name = name, createdAt = Instant.ofEpochMilli(existing.createdAt)).toEntity())
        }
    }

    private suspend fun cleanName(raw: String, exceptId: Long): String {
        val name = raw.trim()
        require(name.isNotEmpty()) { "Group name is empty" }
        if (dao.countByName(name, exceptId) > 0) throw DuplicateNameException("A group named \"$name\" already exists")
        return name
    }

    override suspend fun setArchived(id: Long, archived: Boolean) {
        val existing = dao.getById(id) ?: return
        dao.update(existing.copy(isArchived = archived))
    }

    override suspend fun delete(id: Long) {
        dao.delete(id)
    }

    override suspend fun transactionCount(id: Long) = dao.transactionCount(id)
}

@Singleton
class RoomCategoryRepository @Inject constructor(
    private val db: HisaabDatabase,
    private val clock: Clock,
) : CategoryRepository {

    private val dao = db.categoryDao()

    override fun observeAll() = dao.observeAll().map { list -> list.map { it.toModel() } }

    override fun observe(kind: CategoryKind, includeArchived: Boolean) =
        dao.observeByKind(kind, includeArchived).map { list -> list.map { it.toModel() } }

    override suspend fun get(id: Long) = dao.getById(id)?.toModel()

    override suspend fun add(category: Category): Long = db.withTransaction {
        val name = category.name.trim()
        require(name.isNotEmpty()) { "Category name is empty" }
        checkParent(category)
        if (dao.countWithName(name, category.kind, category.parentId, excludeId = 0) > 0) {
            throw DuplicateNameException("A category named \"$name\" already exists")
        }
        val sort = dao.maxSortOrder(category.kind) + 1
        dao.insert(category.copy(id = 0, name = name, isDefault = false, sortOrder = sort).toEntity(clock.millis()))
    }

    override suspend fun update(category: Category) {
        db.withTransaction {
            val existing = requireNotNull(dao.getById(category.id)) { "Category ${category.id} not found" }
            val name = category.name.trim()
            require(name.isNotEmpty()) { "Category name is empty" }
            require(category.kind == existing.kind) { "A category's kind can't change" }
            require(category.parentId != category.id) { "A category can't be its own parent" }
            checkParent(category)
            if (dao.countWithName(name, category.kind, category.parentId, excludeId = category.id) > 0) {
                throw DuplicateNameException("A category named \"$name\" already exists")
            }
            dao.update(category.copy(name = name).toEntity(existing.createdAt))
        }
    }

    /** Only one level of subcategories, and a subcategory must share its parent's kind. */
    private suspend fun checkParent(category: Category) {
        val parentId = category.parentId ?: return
        val parent = requireNotNull(dao.getById(parentId)) { "Parent category $parentId not found" }
        require(parent.parentId == null) { "Subcategories can't have their own subcategories" }
        require(parent.kind == category.kind) { "Subcategory kind must match its parent" }
        if (category.id != 0L) require(dao.countChildren(category.id) == 0) { "A category with subcategories can't become one" }
    }

    override suspend fun setArchived(id: Long, archived: Boolean) {
        val existing = dao.getById(id) ?: return
        dao.update(existing.copy(isArchived = archived))
    }

    override suspend fun reassignAndDelete(id: Long, replacementId: Long) {
        db.withTransaction {
            require(id != replacementId) { "Replacement must be a different category" }
            val from = requireNotNull(dao.getById(id)) { "Category $id not found" }
            val to = requireNotNull(dao.getById(replacementId)) { "Category $replacementId not found" }
            require(from.kind == to.kind) { "Replacement must be the same kind" }
            if (dao.countChildren(id) > 0) throw InUseException("Move or delete its subcategories first")
            val now = clock.millis()
            db.transactionDao().reassignCategory(id, replacementId, now)
            db.merchantRuleDao().reassignCategory(id, replacementId, now)
            db.recurringDao().reassignCategory(id, replacementId, now)
            dao.delete(id)
        }
    }

    override suspend fun delete(id: Long) {
        db.withTransaction {
            if (dao.countChildren(id) > 0) throw InUseException("Move or delete its subcategories first")
            if (db.transactionDao().countForCategory(id) > 0) throw InUseException("Transactions use this category")
            if (db.recurringDao().countForCategory(id) > 0) throw InUseException("A recurring entry uses this category")
            // Merchant rules pointing here are removed with it (FK CASCADE).
            dao.delete(id)
        }
    }

    override suspend fun transactionCount(id: Long) = db.transactionDao().countForCategory(id)
}

@Singleton
class RoomAccountRepository @Inject constructor(
    private val db: HisaabDatabase,
    private val clock: Clock,
) : AccountRepository {

    private val dao = db.accountDao()

    override fun observeAll(includeArchived: Boolean) =
        dao.observeAll(includeArchived).map { list -> list.map { it.toModel() } }

    override fun observeBalances(includeArchived: Boolean): Flow<List<AccountBalance>> =
        dao.observeBalances(includeArchived).map { rows -> rows.map { AccountBalance(it.accountId, Money(it.balanceMinor)) } }

    override suspend fun get(id: Long) = dao.getById(id)?.toModel()

    override suspend fun findByMask(institution: String?, maskLast4: String) =
        dao.findByMask(institution, maskLast4)?.toModel()

    override suspend fun add(account: Account): Long {
        require(account.name.isNotBlank()) { "Account name is empty" }
        val now = clock.millis()
        return dao.insert(account.copy(id = 0).toEntity(createdAt = now, updatedAt = now))
    }

    override suspend fun update(account: Account) {
        db.withTransaction {
            require(account.name.isNotBlank()) { "Account name is empty" }
            val existing = requireNotNull(dao.getById(account.id)) { "Account ${account.id} not found" }
            dao.update(account.toEntity(createdAt = existing.createdAt, updatedAt = clock.millis()))
        }
    }

    override suspend fun setArchived(id: Long, archived: Boolean) {
        val existing = dao.getById(id) ?: return
        dao.update(existing.copy(isArchived = archived, updatedAt = clock.millis()))
    }

    override suspend fun delete(id: Long) {
        db.withTransaction {
            if (db.transactionDao().countForAccount(id) > 0) {
                throw InUseException("Account has transactions; archive it instead")
            }
            dao.delete(id)
        }
    }
}

@Singleton
class RoomMerchantRuleRepository @Inject constructor(
    private val db: HisaabDatabase,
    private val clock: Clock,
) : MerchantRuleRepository {

    private val dao = db.merchantRuleDao()

    override fun observeAll() = dao.observeAll().map { list -> list.map { it.toModel() } }

    override suspend fun categorize(merchant: String): MerchantRule? {
        val rule = MerchantRuleMatcher.bestMatch(merchant, dao.getAll().map { it.toModel() }) ?: return null
        dao.incrementHit(rule.id, clock.millis())
        return rule
    }

    override suspend fun suggest(merchant: String): MerchantRule? =
        MerchantRuleMatcher.bestMatch(merchant, dao.getAll().map { it.toModel() })

    override suspend fun learn(merchant: String, categoryId: Long): LearnedRule? {
        if (categoryId == DefaultSeed.OTHER_EXPENSE || categoryId == DefaultSeed.OTHER_INCOME) return null
        val learned = MerchantRuleMatcher.learnedRuleFor(merchant, categoryId) ?: return null
        return db.withTransaction {
            val category = db.categoryDao().getById(categoryId) ?: return@withTransaction null
            val now = clock.millis()
            // A name the user's own rule gave ("Amazon" for "AMZN MKTP IN"): future messages carry the raw name, so
            // an EXACT rule on "amazon" would never match them. Update the category of the rule that renamed it instead.
            renamingRule(merchant)?.let { rule ->
                return@withTransaction learnIntoUserRule(rule, merchant, categoryId, category.kind, now)
            }
            val existing = dao.find(learned.pattern, learned.matchType)
            // A rule the user wrote for this pattern is theirs to change; built-in/learned rules are overridden.
            if (existing?.origin == RuleOrigin.USER) return@withTransaction null
            val ruleChanged = existing == null || existing.categoryId != categoryId || existing.origin != RuleOrigin.LEARNED
            when {
                existing == null -> dao.insert(learned.toEntity(now))
                ruleChanged -> dao.update(
                    existing.copy(categoryId = categoryId, origin = learned.origin, displayName = learned.displayName, updatedAt = now),
                )
            }
            val moved = refileEarlier(learned.pattern, categoryId, category.kind, now)
            LearnedRule(
                merchant = merchant.trim(),
                categoryId = categoryId,
                pattern = learned.pattern,
                previous = existing?.toModel(),
                moved = moved,
                ruleChanged = ruleChanged,
            )
        }
    }

    private suspend fun renamingRule(merchant: String): MerchantRuleEntity? {
        val name = merchant.trim()
        return dao.getAll().firstOrNull { it.origin == RuleOrigin.USER && it.displayName?.equals(name, ignoreCase = true) == true }
    }

    private suspend fun learnIfChanged(rule: MerchantRuleEntity, categoryId: Long, now: Long): Boolean {
        if (rule.categoryId == categoryId) return false
        dao.update(rule.copy(categoryId = categoryId, updatedAt = now))
        return true
    }

    private suspend fun learnIntoUserRule(rule: MerchantRuleEntity, merchant: String, categoryId: Long, kind: CategoryKind, now: Long): LearnedRule {
        val changed = learnIfChanged(rule, categoryId, now)
        return LearnedRule(
            merchant = merchant.trim(),
            categoryId = categoryId,
            pattern = rule.pattern,
            matchType = rule.matchType,
            previous = rule.toModel(),
            moved = refileEarlier(MerchantNormalizer.normalize(merchant), categoryId, kind, now),
            ruleChanged = changed,
        )
    }

    /** Moves same-kind transactions from this merchant that are still in "Other" (or have no category). */
    private suspend fun refileEarlier(pattern: String, categoryId: Long, kind: CategoryKind, now: Long): Map<Long, Long?> {
        val types = TxnType.entries.filter { it.requiredCategoryKind() == kind }
        val fallback = if (kind == CategoryKind.EXPENSE) DefaultSeed.OTHER_EXPENSE else DefaultSeed.OTHER_INCOME
        val rows = db.transactionDao().uncategorisedWithMerchant(types, fallback)
            .filter { MerchantNormalizer.normalize(it.merchant) == pattern }
        rows.groupBy { it.categoryId }.forEach { (from, group) ->
            group.map { it.id }.chunked(SQL_CHUNK).forEach { ids -> db.transactionDao().moveCategory(ids, from, categoryId, now) }
        }
        return rows.associate { it.id to it.categoryId }
    }

    override suspend fun undoLearn(learned: LearnedRule): Boolean = db.withTransaction {
        val current = dao.find(learned.pattern, learned.matchType)
        // Changed again since (by another pick or by the user): that newer choice stands.
        if (current == null || current.categoryId != learned.categoryId) return@withTransaction false
        val now = clock.millis()
        if (learned.ruleChanged) {
            val previous = learned.previous
            if (previous == null) dao.delete(current.id)
            else dao.update(current.copy(categoryId = previous.categoryId, origin = previous.origin, displayName = previous.displayName, updatedAt = now))
        }
        learned.moved.entries.groupBy({ it.value }, { it.key }).forEach { (from, ids) ->
            ids.chunked(SQL_CHUNK).forEach { chunk -> db.transactionDao().moveCategory(chunk, learned.categoryId, from, now) }
        }
        true
    }

    override suspend fun get(id: Long): MerchantRule? = dao.getById(id)?.toModel()

    override suspend fun save(rule: MerchantRule): RuleApplied {
        val pattern = if (rule.matchType == MatchType.REGEX) rule.pattern.trim() else MerchantNormalizer.normalize(rule.pattern)
        require(pattern.isNotEmpty()) { "Enter a merchant name" }
        if (rule.matchType == MatchType.REGEX) {
            require(runCatching { Regex(pattern) }.isSuccess) { "That pattern isn't a valid regular expression" }
        }
        return db.withTransaction {
            val category = db.categoryDao().getById(rule.categoryId) ?: throw IllegalArgumentException("Choose a category")
            val clash = dao.find(pattern, rule.matchType)
            if (clash != null && clash.id != rule.id) throw DuplicateNameException("There's already a rule for “$pattern”")
            val now = clock.millis()
            val saved = rule.copy(
                pattern = pattern,
                displayName = rule.displayName?.trim()?.take(40)?.ifEmpty { null },
                origin = RuleOrigin.USER,
            )
            val id = if (rule.id == 0L) dao.insert(saved.copy(id = 0).toEntity(now)) else saved.id.also { dao.update(saved.toEntity(now)) }
            applyToExisting(saved.copy(id = id), category.kind, now)
        }
    }

    /** Renames and files existing transactions this rule now decides for (not ones a higher-ranked rule wins). */
    private suspend fun applyToExisting(rule: MerchantRule, kind: CategoryKind, now: Long): RuleApplied {
        val all = dao.getAll().map { it.toModel() }
        val winning = db.transactionDao().allWithMerchant()
            .filter { MerchantRuleMatcher.bestMatch(it.merchant, all)?.id == rule.id }
            .map { it.id }
        var renamed = 0
        rule.displayName?.let { name -> winning.chunked(SQL_CHUNK).forEach { renamed += db.transactionDao().rename(it, name, now) } }
        val types = TxnType.entries.filter { it.requiredCategoryKind() == kind }
        val fallback = if (kind == CategoryKind.EXPENSE) DefaultSeed.OTHER_EXPENSE else DefaultSeed.OTHER_INCOME
        var moved = 0
        winning.chunked(SQL_CHUNK).forEach { chunk ->
            val ids = db.transactionDao().filterUncategorised(chunk, types, fallback)
            if (ids.isNotEmpty() && rule.categoryId != fallback) {
                moved += db.transactionDao().moveCategory(ids, null, rule.categoryId, now) +
                    db.transactionDao().moveCategory(ids, fallback, rule.categoryId, now)
            }
        }
        return RuleApplied(rule.id, renamed, moved)
    }

    override suspend fun delete(id: Long) {
        dao.delete(id)
    }

    private companion object {
        /** Stays under SQLite's 999 bound-parameter limit for `IN (...)`. */
        const val SQL_CHUNK = 500
    }
}
