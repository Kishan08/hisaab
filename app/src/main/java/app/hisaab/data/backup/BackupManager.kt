package app.hisaab.data.backup

import app.hisaab.data.database.entity.BudgetEntity
import app.hisaab.core.model.Institutions
import app.hisaab.core.model.TxnType
import androidx.room.withTransaction
import app.hisaab.BuildConfig
import app.hisaab.data.database.HisaabDatabase
import app.hisaab.data.database.entity.MerchantRuleEntity
import app.hisaab.data.database.entity.MonthlyReportEntity
import app.hisaab.data.database.entity.ParserRuleEntity
import app.hisaab.data.database.entity.ReminderStateEntity
import app.hisaab.data.database.entity.SmsLogEntity
import app.hisaab.data.database.entity.RecurringAmountEntity
import app.hisaab.data.database.entity.TransactionEntity
import app.hisaab.data.database.entity.TransactionLineEntity
import app.hisaab.data.preferences.UserPreferencesRepository
import kotlinx.coroutines.flow.first
import java.time.Clock
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/** What a restore did. */
data class RestoreResult(
    val transactionsAdded: Int,
    val transactionsSkipped: Int,
    val categoriesAdded: Int,
    val accountsAdded: Int,
    val reportsAdded: Int,
    val rulesAdded: Int,
    val smsTextAdded: Int = 0,
    val groupsAdded: Int = 0,
)

/**
 * Makes and restores full backups. Restore merges into what's on the phone and never deletes anything:
 * categories, groups and accounts are matched by name (accounts also by bank and last 4 digits), and transactions that
 * already exist (same UPI/bank reference, same SMS, or same amount, type, time, account and merchant) are skipped.
 * Everything happens in one database transaction, so a failed restore changes nothing.
 */
@Singleton
class BackupManager @Inject constructor(
    private val db: HisaabDatabase,
    private val prefs: UserPreferencesRepository,
    private val clock: Clock,
) {
    private val dao = db.backupDao()

    /**
     * [includeSmsText] adds the stored bank SMS. The UI passes true only for password-protected backups, so message
     * text never ends up in a plain JSON file.
     */
    suspend fun create(includeSmsText: Boolean = false): Backup {
        val g = prefs.general.first()
        val a = prefs.appearance.first()
        return db.withTransaction {
            Backup(
                createdAtMillis = clock.millis(),
                appVersion = BuildConfig.VERSION_NAME,
                preferences = BackupPreferences(a.themeMode, a.dynamicColor, g.currency, g.notificationsEnabled, g.reminderDay, g.reminderMinuteOfDay, g.budgetAlerts),
                accounts = dao.accounts().map { it.toBackup() },
                categories = dao.categories().map { it.toBackup() },
                transactions = dao.lines().groupBy { it.transactionId }.let { lines ->
                    dao.transactions().map { it.toBackup(lines[it.id].orEmpty()) }
                },
                groups = dao.groups().map { it.toBackup() },
                recurring = db.recurringDao().let { r ->
                    val amounts = r.allAmounts().groupBy { it.ruleId }
                    r.allRules().map { it.toBackup(amounts[it.id].orEmpty()) }
                },
                budgets = db.budgetDao().all().map { BackupBudget(it.categoryId, it.limitMinor) },
                merchantRules = dao.merchantRules().map {
                    BackupMerchantRule(it.pattern, it.matchType, it.categoryId, it.displayName, it.origin, it.priority, it.hitCount, it.updatedAt)
                },
                parserRules = dao.parserRules().map {
                    BackupParserRule(it.name, it.senderRegex, it.bodyRegex, it.fieldMapJson, it.txnTypeHint, it.enabled, it.createdAt)
                },
                reports = dao.reports().map { BackupReport(it.yearMonth, it.revision, it.generatedAt, it.isCurrent, it.schemaVersion, it.payloadJson) },
                reminders = dao.reminders().map { BackupReminder(it.yearMonth, it.dismissedAt, it.snoozedUntil, it.notifiedAt) },
                smsMessages = if (!includeSmsText) emptyList() else db.smsLogDao().allStored().map {
                    BackupSms(it.sender, it.receivedAt, it.fingerprint, it.parseResult, it.templateId, it.body.orEmpty(), it.rejectReason)
                },
            )
        }
    }

    suspend fun restore(b: Backup): RestoreResult {
        BackupValidator.validate(b)
        val result = db.withTransaction { merge(b) }
        val p = b.preferences
        prefs.setThemeMode(p.themeMode)
        prefs.setDynamicColor(p.dynamicColor)
        prefs.setCurrency(p.currency)
        prefs.setNotificationsEnabled(p.notificationsEnabled)
        prefs.setReminder(p.reminderDay, p.reminderMinuteOfDay)
        p.budgetAlerts?.let { prefs.setBudgetAlerts(it) }
        return result
    }

    private suspend fun merge(b: Backup): RestoreResult {
        val now = clock.millis()

        // Categories: parents first, matched by name (any case), kind and parent.
        val existingCats = dao.categories().toMutableList()
        val catMap = HashMap<Long, Long>()
        var catsAdded = 0
        b.categories.sortedBy { if (it.parentId == null) 0 else 1 }.forEach { c ->
            val parent = c.parentId?.let { catMap.getValue(it) }
            val match = existingCats.firstOrNull { it.kind == c.kind && it.parentId == parent && it.name.equals(c.name, ignoreCase = true) }
            catMap[c.id] = match?.id ?: run {
                val e = c.toEntity().copy(id = 0, name = c.name.trim(), parentId = parent, isDefault = false)
                catsAdded++
                dao.insertCategory(e).also { existingCats += e.copy(id = it) }
            }
        }

        // Accounts: by bank + last 4 digits when known, otherwise by name and type.
        val existingAccounts = dao.accounts().toMutableList()
        val accMap = HashMap<Long, Long>()
        var accountsAdded = 0
        b.accounts.forEach { a ->
            val match = existingAccounts.firstOrNull { e ->
                if (a.maskLast4 != null) e.maskLast4 == a.maskLast4 && Institutions.same(e.institution, a.institution)
                else e.maskLast4 == null && e.type == a.type && e.name.equals(a.name, ignoreCase = true)
            }
            accMap[a.id] = match?.id ?: run {
                val e = a.toEntity().copy(id = 0, name = a.name.trim(), updatedAt = now)
                accountsAdded++
                dao.insertAccount(e).also { existingAccounts += e.copy(id = it) }
            }
        }

        // Groups: matched by name (any case).
        val groupMap = HashMap<Long, Long>()
        var groupsAdded = 0
        b.groups.forEach { g ->
            groupMap[g.id] = dao.groupByName(g.name.trim())?.id ?: run {
                groupsAdded++
                dao.insertGroup(g.toEntity().copy(id = 0, name = g.name.trim()))
            }
        }

        // Recurring rules: matched by name (any case) and type. A matched rule keeps its own schedule and amounts.
        val recurringDao = db.recurringDao()
        val ruleMap = HashMap<Long, Long>()
        val existingRules = recurringDao.allRules()
        b.recurring.forEach { r ->
            ruleMap[r.id] = existingRules.firstOrNull { it.type == r.type && it.name.equals(r.name.trim(), ignoreCase = true) }?.id
                ?: run {
                    val id = recurringDao.insertRule(
                        r.toEntity().copy(
                            id = 0,
                            categoryId = catMap.getValue(r.categoryId),
                            accountId = r.accountId?.let(accMap::getValue),
                            groupId = r.groupId?.let(groupMap::getValue),
                        ),
                    )
                    r.amounts.forEach { (month, minor) -> recurringDao.upsertAmount(RecurringAmountEntity(ruleId = id, fromMonth = month, amountMinor = minor)) }
                    id
                }
        }

        // Budgets: a limit already on the phone wins.
        b.budgets.forEach { budget ->
            val category = budget.categoryId?.let(catMap::getValue)
            if (db.budgetDao().find(category) == null) db.budgetDao().insert(BudgetEntity(categoryId = category, limitMinor = budget.limitMinor))
        }

        // Transactions, skipping ones already on the phone.
        val existing = dao.transactions()
        // Rows added below join these too, so a backup holding the same transaction twice restores it once.
        val byUpi = HashMap<Pair<String?, TxnType>, TransactionEntity>()
        val byBank = HashMap<Triple<String?, Long?, TxnType>, TransactionEntity>()
        val byFingerprint = HashMap<String, TransactionEntity>()
        val bySignature = HashMap<String, TransactionEntity>()
        fun remember(e: TransactionEntity) {
            if (e.upiRef != null) byUpi[e.upiRef to e.type] = e
            if (e.bankRef != null) byBank[Triple(e.bankRef, e.accountId, e.type)] = e
            e.smsFingerprint?.let { byFingerprint[it] = e }
            bySignature[signature(e.type.name, e.amountMinor, e.occurredAt, e.accountId, e.merchant)] = e
        }
        existing.forEach(::remember)
        val txnMap = HashMap<Long, Long>()
        var added = 0
        var skipped = 0
        b.transactions.forEach { t ->
            val account = t.accountId?.let(accMap::getValue)
            val dup = t.upiRef?.let { byUpi[it to t.type] }
                ?: t.bankRef?.let { byBank[Triple(it, account, t.type)] }
                ?: t.smsFingerprint?.let { byFingerprint[it] }
                ?: bySignature[signature(t.type.name, t.amountMinor, t.occurredAt, account, t.merchant)]
            if (dup != null) {
                txnMap[t.id] = dup.id
                skipped++
                return@forEach
            }
            val e = t.toEntity().copy(
                id = 0,
                categoryId = t.categoryId?.let(catMap::getValue),
                accountId = account,
                toAccountId = t.toAccountId?.let(accMap::getValue),
                linkedTxnId = null, // set below, once every row has its new id
                updatedAt = now,
                groupId = t.groupId?.let(groupMap::getValue),
                // The possible-duplicate link isn't kept; such a row restores as an ordinary unconfirmed one.
                duplicateOfId = null,
            ).let { e ->
                // A month the rule already logged on this phone keeps that entry's link; this one restores unlinked.
                val rule = t.recurringRuleId?.let(ruleMap::get)
                val month = t.recurringMonth
                if (rule != null && month != null && recurringDao.entryFor(rule, month) == null) e.copy(recurringRuleId = rule)
                else e.copy(recurringRuleId = null, recurringMonth = null)
            }
            // A clash on a unique reference means it's already here in another form: count it as skipped.
            val id = try {
                dao.insertTransaction(e).also { id ->
                    db.transactionDao().insertLines(
                        t.lines.mapIndexed { i, l ->
                            TransactionLineEntity(0, id, i, l.kind, l.name, l.quantityMilli, l.amountMinor, l.categoryId?.let(catMap::getValue))
                        },
                    )
                }
            } catch (c: android.database.sqlite.SQLiteConstraintException) {
                null
            }
            if (id == null) skipped++ else {
                txnMap[t.id] = id
                remember(e.copy(id = id))
                added++
            }
        }
        // Links (refund ↔ purchase, transfer pairs) once every row has its new id.
        // A row already on the phone gets the link too when it has none and its partner is new (both directions).
        val existingById = existing.associateBy { it.id }
        b.transactions.forEach { t ->
            val linked = t.linkedTxnId?.let(txnMap::get) ?: return@forEach
            val id = txnMap[t.id] ?: return@forEach
            val old = existingById[id]
            if (old == null || (old.linkedTxnId == null && linked !in existingById)) dao.setLinked(id, linked)
        }

        // Rules the phone doesn't have yet.
        var rules = 0
        val haveMerchant = dao.merchantRules().map { it.pattern.lowercase(Locale.ROOT) to it.matchType }.toMutableSet()
        b.merchantRules.forEach { r ->
            if (haveMerchant.add(r.pattern.lowercase(Locale.ROOT) to r.matchType)) {
                dao.insertMerchantRule(MerchantRuleEntity(0, r.pattern, r.matchType, catMap.getValue(r.categoryId), r.displayName, r.origin, r.priority, r.hitCount, r.updatedAt))
                rules++
            }
        }
        val haveParser = dao.parserRules().map { it.name.lowercase(Locale.ROOT) to it.bodyRegex }.toMutableSet()
        b.parserRules.forEach { r ->
            if (haveParser.add(r.name.lowercase(Locale.ROOT) to r.bodyRegex)) {
                dao.insertParserRule(ParserRuleEntity(0, r.name, r.senderRegex, r.bodyRegex, r.fieldMapJson, r.txnTypeHint, r.enabled, r.createdAt))
                rules++
            }
        }

        // Reports for months that have none here; months with reports on the phone keep theirs.
        val haveMonths = dao.reports().map { it.yearMonth }.toSet()
        var reports = 0
        b.reports.filter { it.yearMonth !in haveMonths }.forEach { r ->
            dao.insertReport(MonthlyReportEntity(0, r.yearMonth, r.revision, r.generatedAt, r.isCurrent, false, r.schemaVersion, r.payloadJson))
            reports++
        }
        b.reminders.forEach { dao.insertReminder(ReminderStateEntity(it.yearMonth, it.dismissedAt, it.snoozedUntil, it.notifiedAt)) }

        // Stored SMS by fingerprint: new ones are added, ones already seen here get their text if they had none.
        val smsLog = db.smsLogDao()
        var smsText = 0
        b.smsMessages.forEach { m ->
            val text = m.body.take(app.hisaab.sms.SmsTextPolicy.MAX_LENGTH).ifBlank { return@forEach }
            val inserted = smsLog.insert(SmsLogEntity(0, m.sender, m.receivedAt, m.fingerprint, m.parseResult, m.templateId, text, m.rejectReason))
            if (inserted != -1L || smsLog.fillBody(m.fingerprint, text, m.rejectReason) > 0) smsText++
        }

        return RestoreResult(added, skipped, catsAdded, accountsAdded, reports, rules, smsText, groupsAdded)
    }

    private fun signature(type: String, amount: Long, at: Long, account: Long?, merchant: String?) =
        "$type|$amount|$at|$account|${merchant?.trim()?.lowercase(Locale.ROOT)}"
}
