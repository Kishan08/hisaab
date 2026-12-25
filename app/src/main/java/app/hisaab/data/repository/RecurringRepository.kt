package app.hisaab.data.repository

import androidx.room.withTransaction
import app.hisaab.core.model.Money
import app.hisaab.core.model.RecurringAmount
import app.hisaab.core.model.RecurringRule
import app.hisaab.core.model.Transaction
import app.hisaab.core.model.TxnSource
import app.hisaab.core.model.TxnStatus
import app.hisaab.core.model.TxnType
import app.hisaab.data.database.HisaabDatabase
import app.hisaab.data.database.entity.RecurringAmountEntity
import app.hisaab.data.database.entity.RecurringRuleEntity
import app.hisaab.data.database.entity.TransactionEntity
import app.hisaab.data.database.toEntity
import app.hisaab.data.database.toModel
import app.hisaab.domain.recurring.RecurringSchedule
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import java.time.Clock
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import javax.inject.Inject
import javax.inject.Singleton

/** One entry logged by [RecurringRepository.postDue]. */
data class LoggedEntry(val transactionId: Long, val ruleName: String, val amount: Money, val isPossibleDuplicate: Boolean)

/**
 * Recurring rules, their amount history, the monthly logging of due entries, and resolving an auto-logged entry
 * that a bank SMS repeats.
 */
@Singleton
class RecurringRepository @Inject constructor(private val db: HisaabDatabase, private val clock: Clock) {
    private val dao = db.recurringDao()
    private val transactions = db.transactionDao()

    private fun now(): ZonedDateTime = clock.instant().atZone(clock.zone)

    fun observeRules(): Flow<List<RecurringRule>> =
        combine(dao.observeRules(), dao.observeAmounts()) { rules, amounts ->
            val byRule = amounts.groupBy { it.ruleId }
            rules.map { it.toModel(byRule[it.id].orEmpty()) }
        }

    suspend fun get(id: Long): RecurringRule? = dao.getRule(id)?.let { it.toModel(dao.amountsFor(id)) }

    /**
     * Saves a new rule starting at [RecurringRule.startMonth] with [amount]. With [fromTransactionId] (the "make
     * recurring" action) that transaction becomes the entry for its month, so the month isn't logged twice.
     */
    suspend fun create(rule: RecurringRule, amount: Money, fromTransactionId: Long? = null): Long = db.withTransaction {
        require(amount.isPositive) { "amount must be more than zero" }
        val millis = clock.millis()
        val source = fromTransactionId?.let { transactions.getById(it) }
        // The month it happened in, not the month it's reported in (salary counted in the next month).
        val linkedMonth = source?.let { YearMonth.from(Instant.ofEpochMilli(it.occurredAt).atZone(ZoneId.of(it.zoneId))) }
        // Months between that transaction and now count as handled (the user may have logged them by hand), so
        // logging starts at the next due date instead of filling in the past.
        val toSave = if (linkedMonth == null) rule else {
            val handled = listOfNotNull(linkedMonth, rule.postedThrough, RecurringSchedule.postedThroughOnResume(rule, now())).max()
            rule.copy(postedThrough = handled)
        }
        val id = dao.insertRule(toSave.toEntity(createdAt = millis, updatedAt = millis))
        dao.upsertAmount(RecurringAmountEntity(ruleId = id, fromMonth = rule.startMonth.toString(), amountMinor = amount.minor))
        if (source != null && linkedMonth != null) {
            transactions.update(source.copy(recurringRuleId = id, recurringMonth = linkedMonth.toString(), updatedAt = millis))
        }
        id
    }

    /** Saves everything but the amount, which [changeAmount] handles. Months already logged are left as they were. */
    suspend fun update(rule: RecurringRule) = db.withTransaction {
        val old = requireNotNull(dao.getRule(rule.id)) { "no such rule" }
        val startChanged = old.startMonth != rule.startMonth.toString()
        if (startChanged) {
            require(old.postedThrough == null) { "start can't move once entries are logged" }
            // Before anything is logged the rule has one amount; it follows the new start.
            val first = dao.amountsFor(rule.id).first()
            dao.deleteAmountsFrom(rule.id, "0000-00")
            dao.upsertAmount(first.copy(id = 0, fromMonth = rule.startMonth.toString()))
        }
        dao.updateRule(rule.copy(postedThrough = old.postedThrough?.let(YearMonth::parse), isPaused = old.isPaused).toEntity(old.createdAt, clock.millis()))
    }

    /** The entry already logged for this month, if any: changing the amount then asks whether to change it too. */
    suspend fun loggedThisMonth(ruleId: Long): Transaction? =
        dao.entryFor(ruleId, YearMonth.from(now()).toString())?.toModel()

    /**
     * New amount from this month, or from next month when [includeThisMonth] is false. Past months keep theirs.
     * With [includeThisMonth], an entry already logged this month takes the new amount too.
     */
    suspend fun changeAmount(ruleId: Long, amount: Money, includeThisMonth: Boolean) = db.withTransaction {
        require(amount.isPositive) { "amount must be more than zero" }
        val rule = requireNotNull(get(ruleId)) { "no such rule" }
        val thisMonth = YearMonth.from(now())
        val from = maxOf(if (includeThisMonth) thisMonth else thisMonth.plusMonths(1), rule.startMonth)
        dao.deleteAmountsFrom(ruleId, from.toString())
        dao.upsertAmount(RecurringAmountEntity(ruleId = ruleId, fromMonth = from.toString(), amountMinor = amount.minor))
        if (includeThisMonth) {
            dao.entryFor(ruleId, thisMonth.toString())?.let { e ->
                transactions.update(e.copy(amountMinor = amount.minor, updatedAt = clock.millis()))
            }
        }
        dao.getRule(ruleId)?.let { dao.updateRule(it.copy(updatedAt = clock.millis())) }
    }

    /** Pausing stops logging; months due while paused are skipped, not caught up on resume. */
    suspend fun setPaused(ruleId: Long, paused: Boolean) = db.withTransaction {
        val entity = requireNotNull(dao.getRule(ruleId)) { "no such rule" }
        if (entity.isPaused == paused) return@withTransaction
        val rule = entity.toModel(emptyList())
        val postedThrough = if (paused) rule.postedThrough else RecurringSchedule.postedThroughOnResume(rule, now())
        dao.updateRule(entity.copy(isPaused = paused, postedThrough = postedThrough?.toString(), updatedAt = clock.millis()))
    }

    /** Deletes the rule. Entries it already logged stay, as normal transactions. */
    suspend fun delete(ruleId: Long) {
        dao.deleteRule(ruleId)
    }

    /** When the next entry of any rule falls due, or null. */
    /**
     * The soonest due date of any rule that is still ahead of [after]. A due date already past (not logged yet, e.g.
     * right after a restore) is left out, so it can't hide the next real one; [postDue] catches those up.
     */
    suspend fun nextDue(after: ZonedDateTime): ZonedDateTime? =
        dao.allRules().mapNotNull { e -> RecurringSchedule.nextDue(e.toModel(emptyList()), after.zone) }
            .filter { it.isAfter(after) }
            .minOrNull()

    /**
     * Logs every month that has come due, oldest first; safe to run again at any time. An entry with a bank SMS of
     * the same type and amount close by is held unconfirmed as a possible duplicate, for the user to decide.
     */
    suspend fun postDue(): List<LoggedEntry> {
        val now = now()
        val logged = mutableListOf<LoggedEntry>()
        dao.allRules().forEach { listed ->
            // Read again inside the transaction, so an edit, skip or another run in between isn't overwritten.
            db.withTransaction {
                val entity = dao.getRule(listed.id) ?: return@withTransaction
                val rule = entity.toModel(dao.amountsFor(entity.id))
                val due = RecurringSchedule.dueMonths(rule, now)
                if (due.isEmpty() || rule.amounts.isEmpty()) return@withTransaction
                due.forEach { month ->
                    if (dao.entryFor(rule.id, month.toString()) == null) {
                        val entry = RecurringSchedule.entryFor(rule, month, now.zone, now.toInstant())
                        val twin = findTwin(entry) { type, lo, hi, from, to, center -> dao.findSmsTwin(type, lo, hi, from, to, center) }
                        val toInsert = if (twin == null) entry else entry.copy(status = TxnStatus.UNVERIFIED, duplicateOfId = twin)
                        val id = transactions.insert(toInsert.toEntity())
                        logged += LoggedEntry(id, rule.name, entry.amount, isPossibleDuplicate = twin != null)
                    }
                }
                dao.updateRule(entity.copy(postedThrough = due.last().toString(), updatedAt = clock.millis()))
            }
        }
        return logged
    }

    /** An auto-logged row that a new bank SMS [txn] probably repeats, or null. */
    suspend fun loggedTwinOf(txn: Transaction): Long? =
        if (txn.source != TxnSource.SMS) null
        else findTwin(txn) { type, lo, hi, from, to, center -> dao.findLoggedTwin(type, lo, hi, from, to, center) }

    private suspend fun findTwin(
        txn: Transaction,
        query: suspend (TxnType, Long, Long, Long, Long, Long) -> TransactionEntity?,
    ): Long? {
        val center = txn.occurredAt.toEpochMilli()
        val window = RecurringSchedule.DUPLICATE_WINDOW.toMillis()
        // Salary and bills move a little month to month, so a near amount counts too; the user decides either way.
        val slack = txn.amount.minor * RecurringSchedule.DUPLICATE_AMOUNT_PCT / 100
        return query(txn.type, txn.amount.minor - slack, txn.amount.minor + slack, center - window, center + window, center)?.id
    }

    /**
     * Keeps one row for the payment: the one logged first (by a rule or the user), which takes the bank SMS details (account, references,
     * the actual date). [duplicateId] is the row held as a possible duplicate, whichever of the two it is.
     */
    suspend fun mergeDuplicate(duplicateId: Long): Long? = db.withTransaction {
        val dup = transactions.getById(duplicateId) ?: return@withTransaction null
        val other = dup.duplicateOfId?.let { transactions.getById(it) }
        if (other == null) {
            keepBothInternal(duplicateId)
            return@withTransaction duplicateId
        }
        val (logged, sms) = if (dup.recurringRuleId != null) dup to other else other to dup
        // The counted month follows the bank's date, keeping the rule's shift (salary counted in the next month).
        val shift = ChronoUnit.MONTHS.between(localMonth(logged), YearMonth.parse(logged.attributedMonth))
        // The SMS row goes first: its references are unique and move to the kept row.
        // Its items go with it, unless the kept row has its own.
        if (transactions.linesOf(logged.id).isEmpty()) transactions.moveLines(sms.id, logged.id)
        transactions.delete(sms.id)
        transactions.update(
            logged.copy(
                amountMinor = sms.amountMinor, // what the bank actually moved
                currency = sms.currency,
                merchant = logged.merchant ?: sms.merchant,
                accountId = sms.accountId ?: logged.accountId,
                paymentMethod = sms.paymentMethod,
                detail = sms.detail,
                occurredAt = sms.occurredAt,
                zoneId = sms.zoneId,
                attributedMonth = localMonth(sms).plusMonths(shift).toString(),
                upiRef = sms.upiRef ?: logged.upiRef,
                bankRef = sms.bankRef,
                smsFingerprint = sms.smsFingerprint,
                smsSender = sms.smsSender,
                confidence = sms.confidence,
                groupId = logged.groupId ?: sms.groupId,
                status = TxnStatus.VERIFIED,
                duplicateOfId = null,
                updatedAt = clock.millis(),
            ),
        )
        logged.id
    }

    private fun localMonth(e: TransactionEntity): YearMonth =
        YearMonth.from(Instant.ofEpochMilli(e.occurredAt).atZone(ZoneId.of(e.zoneId)))

    /** They're two payments after all: confirms the held row. */
    suspend fun keepBoth(duplicateId: Long) = db.withTransaction { keepBothInternal(duplicateId) }

    private suspend fun keepBothInternal(duplicateId: Long) {
        val dup = transactions.getById(duplicateId) ?: return
        transactions.update(dup.copy(status = TxnStatus.VERIFIED, duplicateOfId = null, updatedAt = clock.millis()))
    }

    /** "Skip this month" on the logged notification: removes the entry; it isn't logged again. */
    suspend fun skip(transactionId: Long): Boolean {
        val t = transactions.getById(transactionId) ?: return false
        // Once a bank SMS is merged in, the row records a real payment: skipping must not delete it.
        val hasBankRecord = t.smsFingerprint != null || t.upiRef != null || t.bankRef != null
        if (t.recurringRuleId == null || hasBankRecord) return false
        transactions.delete(transactionId)
        return true
    }
}

private fun RecurringRuleEntity.toModel(amounts: List<RecurringAmountEntity>) = RecurringRule(
    id = id,
    name = name,
    type = type,
    categoryId = categoryId,
    accountId = accountId,
    paymentMethod = paymentMethod,
    merchant = merchant,
    notes = notes,
    groupId = groupId,
    dayOfMonth = dayOfMonth,
    countInNextMonth = countInNextMonth,
    startMonth = YearMonth.parse(startMonth),
    endMonth = endMonth?.let(YearMonth::parse),
    postedThrough = postedThrough?.let(YearMonth::parse),
    isPaused = isPaused,
    amounts = amounts.sortedBy { it.fromMonth }.map { RecurringAmount(YearMonth.parse(it.fromMonth), Money(it.amountMinor)) },
    currency = currency,
)

private fun RecurringRule.toEntity(createdAt: Long, updatedAt: Long) = RecurringRuleEntity(
    id = id,
    name = name.trim(),
    type = type,
    categoryId = categoryId,
    accountId = accountId,
    paymentMethod = paymentMethod,
    merchant = merchant?.trim()?.ifEmpty { null },
    notes = notes?.trim()?.ifEmpty { null },
    groupId = groupId,
    dayOfMonth = dayOfMonth,
    countInNextMonth = countInNextMonth,
    startMonth = startMonth.toString(),
    endMonth = endMonth?.toString(),
    postedThrough = postedThrough?.toString(),
    isPaused = isPaused,
    currency = currency,
    createdAt = createdAt,
    updatedAt = updatedAt,
)
