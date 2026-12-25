package app.hisaab.sms

import androidx.room.withTransaction
import app.hisaab.core.model.Account
import app.hisaab.core.model.AccountType
import app.hisaab.core.model.CategoryKind
import app.hisaab.core.model.Institutions
import app.hisaab.core.model.Money
import app.hisaab.core.model.PaymentMethod
import app.hisaab.core.model.RuleOrigin
import app.hisaab.core.model.SmsParseResult
import app.hisaab.core.model.Transaction
import app.hisaab.core.model.TxnDetail
import app.hisaab.core.model.TxnSource
import app.hisaab.core.model.TxnStatus
import app.hisaab.core.model.TxnType
import app.hisaab.data.database.DefaultSeed
import app.hisaab.data.database.HisaabDatabase
import app.hisaab.data.database.entity.SmsLogEntity
import app.hisaab.data.database.toEntity
import app.hisaab.data.database.toModel
import app.hisaab.data.repository.ParserRuleRepository
import app.hisaab.data.repository.RecurringRepository
import app.hisaab.domain.repository.AccountRepository
import app.hisaab.domain.repository.CategoryRepository
import app.hisaab.domain.repository.DuplicateReason
import app.hisaab.domain.repository.InsertResult
import app.hisaab.domain.repository.MerchantRuleRepository
import app.hisaab.domain.repository.TransactionRepository
import app.hisaab.parser.AccountKind
import app.hisaab.parser.Channel
import app.hisaab.parser.CustomRule
import app.hisaab.parser.ParseOutcome
import app.hisaab.parser.ParsedSms
import app.hisaab.parser.RejectReason
import app.hisaab.parser.SenderResolver
import app.hisaab.parser.SmsFingerprint
import app.hisaab.parser.SmsKind
import app.hisaab.parser.SmsMessage
import app.hisaab.parser.SmsParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import java.time.Clock
import java.time.Duration
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

enum class SmsOrigin {
    /** Just arrived. Notifies. */
    LIVE,
    /** Read back from the phone's inbox. */
    INBOX,
    /** Text the user pasted: any sender is accepted. */
    PASTE,
    /** From an SMS backup file. */
    IMPORT,
}

sealed interface ProcessResult {
    data class Saved(val transactionId: Long, val status: TxnStatus) : ProcessResult
    /** Merged into an existing row (the other half of a transfer, or the debit it reverses). */
    data class Linked(val transactionId: Long) : ProcessResult
    /** Already recorded: this SMS was seen before, or the same payment came in another alert. */
    data class Duplicate(val existingTransactionId: Long?) : ProcessResult
    data class NotFinancial(val reason: RejectReason) : ProcessResult
    data object Failed : ProcessResult
}

/** Shows the result to the user. Separate so tests can run without Android notifications. */
interface DetectionNotifier {
    fun transactionDetected(transaction: Transaction, categoryName: String?, accountName: String?)
}

/**
 * The SMS pipeline after the system hands over a message: parse → log → account → category → save → notify.
 * The text of bank messages is kept in the encrypted database (see [SmsTextPolicy]); it's never logged or forwarded.
 */
@Singleton
class SmsProcessor @Inject constructor(
    private val db: HisaabDatabase,
    private val transactions: TransactionRepository,
    private val accounts: AccountRepository,
    private val categories: CategoryRepository,
    private val merchantRules: MerchantRuleRepository,
    private val parserRules: ParserRuleRepository,
    private val recurring: RecurringRepository,
    private val notifier: DetectionNotifier,
    private val clock: Clock,
) {
    private val smsLog = db.smsLogDao()
    private val txnDao = db.transactionDao()

    /** Parses without saving anything (paste preview, rule tester). */
    suspend fun preview(sms: SmsMessage, origin: SmsOrigin): ParseOutcome =
        parserFor(parserRules.enabledRules()).parse(sms, clock.zone, allowUnknownSender = origin == SmsOrigin.PASTE)

    /** The parser compiles custom rule patterns once; an inbox scan reuses it until the rules change. */
    @Volatile private var parser: Pair<List<CustomRule>, SmsParser>? = null

    private fun parserFor(rules: List<CustomRule>): SmsParser =
        parser?.takeIf { it.first == rules }?.second ?: SmsParser(rules).also { parser = rules to it }

    suspend fun process(sms: SmsMessage, origin: SmsOrigin): ProcessResult {
        val fingerprint = SmsFingerprint.of(sms.sender, sms.body)
        if (smsLog.exists(fingerprint)) return ProcessResult.Duplicate(txnDao.findByFingerprint(fingerprint)?.id)

        val outcome = preview(sms, origin)
        val senderInfo = SenderResolver.resolve(sms.sender)
        val senderCode = senderInfo.code.ifBlank { "(pasted)" }
        val body = SmsTextPolicy.textToKeep(sms.body, outcome, isBankSender = senderInfo.bank != null || origin == SmsOrigin.PASTE)
        if (outcome is ParseOutcome.NotFinancial) {
            // Personal numbers are not logged at all: their senders are other people's phone numbers.
            if (outcome.reason != RejectReason.PERSONAL_SENDER) {
                smsLog.insert(
                    SmsLogEntity(
                        sender = senderCode, receivedAt = sms.receivedAtMillis, fingerprint = fingerprint,
                        parseResult = SmsParseResult.NOT_FINANCIAL, templateId = null, body = body, rejectReason = outcome.reason.name,
                    ),
                )
            }
            return ProcessResult.NotFinancial(outcome.reason)
        }
        val parsed = (outcome as ParseOutcome.Parsed).sms
        fun log(result: SmsParseResult) = SmsLogEntity(
            sender = senderCode, receivedAt = sms.receivedAtMillis, fingerprint = fingerprint,
            parseResult = result, templateId = parsed.templateId, body = body,
        )
        // The log row and the transaction are written together: if the process dies half way, neither is kept
        // and the next scan tries again, instead of finding the message "already seen" with no transaction.
        val result = try {
            db.withTransaction {
                if (smsLog.insert(log(SmsParseResult.PARSED)) == -1L) return@withTransaction ProcessResult.Duplicate(null) // another receiver got here first
                save(parsed, fingerprint, senderCode).also {
                    if (it is ProcessResult.Duplicate) smsLog.setResult(fingerprint, SmsParseResult.DUPLICATE, parsed.templateId)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Rolled back. Keep a FAILED row so the message is listed under SMS messages rather than silently lost.
            smsLog.insert(log(SmsParseResult.FAILED))
            return ProcessResult.Failed
        }
        if (origin == SmsOrigin.LIVE || origin == SmsOrigin.PASTE) notify(result)
        return result
    }

    /**
     * Adds the text to a message logged before text was kept (matched by fingerprint). Re-reads the message only to
     * learn why it was turned down; nothing about its transaction changes. True if text was added.
     */
    suspend fun fillMissingText(sms: SmsMessage): Boolean {
        val fingerprint = SmsFingerprint.of(sms.sender, sms.body)
        val row = smsLog.find(fingerprint) ?: return false
        if (row.body != null) return false
        val outcome = if (row.parseResult == SmsParseResult.NOT_FINANCIAL) preview(sms, SmsOrigin.INBOX) else null
        val isBank = SenderResolver.resolve(sms.sender).bank != null
        val body = when (outcome) {
            null -> SmsTextPolicy.clean(sms.body) // became a transaction (or tried to)
            else -> SmsTextPolicy.textToKeep(sms.body, outcome, isBank)
        } ?: return false
        val reason = (outcome as? ParseOutcome.NotFinancial)?.reason?.name
        return smsLog.fillBody(fingerprint, body, reason) > 0
    }

    private suspend fun notify(result: ProcessResult) {
        val id = when (result) {
            is ProcessResult.Saved -> result.transactionId
            is ProcessResult.Linked -> result.transactionId
            else -> return
        }
        val t = transactions.get(id) ?: return
        notifier.transactionDetected(t, t.categoryId?.let { categories.get(it)?.name }, t.accountId?.let { accounts.get(it)?.name })
    }

    private suspend fun save(p: ParsedSms, fingerprint: String, sender: String): ProcessResult = db.withTransaction {
        val account = resolveAccount(p)
        val at = Instant.ofEpochMilli(p.occurredAtMillis)
        // A name the user chose for this merchant in Merchant rules ("AMZN MKTP IN" shown as "Amazon").
        val shownMerchant = p.merchant?.let { m -> merchantRules.suggest(m)?.takeIf { it.origin == RuleOrigin.USER }?.displayName } ?: p.merchant
        val base = Transaction(
            type = TxnType.EXPENSE,
            detail = detailOf(p),
            amount = Money(p.amountMinor),
            currency = p.currency,
            categoryId = null,
            accountId = account?.id,
            paymentMethod = methodOf(p),
            merchant = shownMerchant,
            occurredAt = at,
            zoneId = clock.zone,
            source = TxnSource.SMS,
            status = if (p.confidence >= CONFIDENT) TxnStatus.VERIFIED else TxnStatus.UNVERIFIED,
            confidence = p.confidence,
            upiRef = p.upiRef,
            bankRef = p.bankRef,
            smsFingerprint = fingerprint,
            smsSender = sender,
        )

        when (p.kind) {
            SmsKind.REVERSAL -> return@withTransaction reversal(base, account?.id)
            SmsKind.FAILED -> return@withTransaction insert(base.copy(type = TxnType.EXCLUDED, detail = TxnDetail.FAILED, status = TxnStatus.VERIFIED))
            else -> Unit
        }

        // A debit on one of the user's accounts and a credit of the same amount on another, minutes apart: a self-transfer.
        if (account != null && p.kind in TRANSFERABLE) pairTransfer(base, account.id, debit = p.kind != SmsKind.CREDIT)?.let { return@withTransaction it }

        val txn = when (p.kind) {
            SmsKind.SPEND -> base.copy(categoryId = categoryFor(p.merchant, CategoryKind.EXPENSE) ?: builtIn(DefaultSeed.OTHER_EXPENSE, CategoryKind.EXPENSE))
            SmsKind.CHARGE -> base.copy(categoryId = builtIn(DefaultSeed.FEES_CHARGES, CategoryKind.EXPENSE), merchant = p.merchant ?: "Bank charges")
            SmsKind.ATM_WITHDRAWAL -> {
                val cash = accounts.observeAll().first().firstOrNull { it.type == AccountType.CASH && !it.isArchived }
                if (cash != null && account != null && cash.id != account.id) {
                    base.copy(type = TxnType.TRANSFER, toAccountId = cash.id, merchant = null, paymentMethod = PaymentMethod.DEBIT_CARD)
                } else {
                    base.copy(categoryId = builtIn(DefaultSeed.OTHER_EXPENSE, CategoryKind.EXPENSE), merchant = p.merchant ?: "Cash withdrawal")
                }
            }
            SmsKind.REFUND -> base.copy(type = TxnType.REFUND, categoryId = categoryFor(p.merchant, CategoryKind.EXPENSE) ?: builtIn(DefaultSeed.OTHER_EXPENSE, CategoryKind.EXPENSE))
            SmsKind.SALARY -> base.copy(type = TxnType.INCOME, categoryId = builtIn(DefaultSeed.SALARY, CategoryKind.INCOME))
            SmsKind.INTEREST -> base.copy(type = TxnType.INCOME, detail = TxnDetail.INTEREST, categoryId = builtIn(DefaultSeed.INTEREST, CategoryKind.INCOME), merchant = p.merchant ?: "Interest")
            // Money in could be income, a friend paying back or a self-transfer: the user decides.
            SmsKind.CREDIT, SmsKind.CASH_DEPOSIT -> base.copy(
                type = TxnType.INCOME,
                categoryId = categoryFor(p.merchant, CategoryKind.INCOME) ?: builtIn(DefaultSeed.OTHER_INCOME, CategoryKind.INCOME),
                status = TxnStatus.UNVERIFIED,
            )
            SmsKind.REVERSAL, SmsKind.FAILED -> error("handled above")
        }
        insert(withLoggedTwin(txn))
    }

    /** A payment already logged from a recurring rule (EMI, salary) is held unconfirmed for the user to merge or keep. */
    private suspend fun withLoggedTwin(t: Transaction): Transaction =
        recurring.loggedTwinOf(t)?.let { t.copy(status = TxnStatus.UNVERIFIED, duplicateOfId = it) } ?: t

    private suspend fun insert(t: Transaction): ProcessResult = when (val r = transactions.add(t)) {
        is InsertResult.Inserted -> ProcessResult.Saved(r.id, t.status)
        is InsertResult.PossibleDuplicate -> ProcessResult.Saved(r.id, TxnStatus.UNVERIFIED)
        is InsertResult.Duplicate -> holdIfAmountDiffers(t, r) ?: ProcessResult.Duplicate(r.existingId)
    }

    /**
     * The user recorded this payment by hand or from a receipt, with its UPI reference but another amount. One of the
     * two is wrong, so the SMS is held for the user to merge or keep. The reference stays with the first row: it's unique.
     */
    private suspend fun holdIfAmountDiffers(t: Transaction, found: InsertResult.Duplicate): ProcessResult? {
        if (found.reason != DuplicateReason.UPI_REF) return null
        val existing = transactions.get(found.existingId) ?: return null
        val byHand = existing.source == TxnSource.MANUAL && existing.smsFingerprint == null && existing.status != TxnStatus.IGNORED
        if (!byHand || (existing.amount == t.amount && existing.currency == t.currency)) return null
        // Both the bank and the UPI app may report one payment; the user is asked once.
        txnDao.findHeldFor(existing.id, t.type, t.amount.minor, t.currency)?.let { return ProcessResult.Duplicate(it.id) }
        return insert(t.copy(upiRef = null, status = TxnStatus.UNVERIFIED, duplicateOfId = existing.id))
    }

    /** Takes the reversed debit out of totals and records the reversal itself (which never counts). */
    private suspend fun reversal(base: Transaction, accountId: Long?): ProcessResult {
        val center = base.occurredAt.toEpochMilli()
        val original = txnDao.findReversedDebit(
            upiRef = base.upiRef, accountId = accountId, amountMinor = base.amount.minor,
            fromMillis = center - REVERSAL_WINDOW.toMillis(), toMillis = center,
        )?.toModel()
        if (original != null && original.status != TxnStatus.IGNORED) transactions.ignore(original.id)
        return insert(base.copy(type = TxnType.EXCLUDED, detail = TxnDetail.REVERSAL, status = TxnStatus.VERIFIED, linkedTxnId = original?.id))
    }

    /**
     * Turns the matching half into one TRANSFER row. It's left unconfirmed: a same-amount payment to a friend
     * at the same moment is unlikely but possible, and transfers don't change spending either way.
     */
    private suspend fun pairTransfer(base: Transaction, accountId: Long, debit: Boolean): ProcessResult? {
        val center = base.occurredAt.toEpochMilli()
        val other = txnDao.findTransferCounterpart(
            type = if (debit) TxnType.INCOME else TxnType.EXPENSE,
            amountMinor = base.amount.minor,
            accountId = accountId,
            fromMillis = center - TRANSFER_WINDOW.toMillis(),
            toMillis = center + TRANSFER_WINDOW.toMillis(),
            centerMillis = center,
        )?.toModel() ?: return null
        val from = if (debit) accountId else other.accountId
        val to = if (debit) other.accountId else accountId
        val merged = other.copy(
            type = TxnType.TRANSFER, categoryId = null, accountId = from, toAccountId = to,
            merchant = null, paymentMethod = PaymentMethod.BANK_TRANSFER, status = TxnStatus.UNVERIFIED,
        )
        transactions.update(merged)
        return ProcessResult.Linked(other.id)
    }

    /** Learned/built-in merchant rule, only if its category fits ([kind]). */
    private suspend fun categoryFor(merchant: String?, kind: CategoryKind): Long? {
        val rule = merchant?.let { merchantRules.categorize(it) } ?: return null
        val category = categories.get(rule.categoryId) ?: return null
        return category.id.takeIf { category.kind == kind && !category.isArchived }
    }

    /** A built-in category the parser relies on, or another of the same kind if the user deleted that one. */
    private suspend fun builtIn(id: Long, kind: CategoryKind): Long? =
        categories.get(id)?.takeIf { it.kind == kind }?.id ?: categories.observe(kind).first().firstOrNull()?.id

    /** Finds the user's account by bank + last digits, creating one the first time it appears. */
    private suspend fun resolveAccount(p: ParsedSms): Account? {
        val mask = p.accountMask ?: return null
        val all = accounts.observeAll(includeArchived = true).first()
        val sameMask = all.filter { it.maskLast4 == mask }
        val match = sameMask.firstOrNull { Institutions.same(it.institution, p.institution) }
            ?: sameMask.singleOrNull { it.institution == null }
        if (match != null) return match
        val type = when (p.accountKind) {
            AccountKind.CREDIT_CARD -> AccountType.CREDIT_CARD
            AccountKind.WALLET -> AccountType.WALLET
            AccountKind.BANK_ACCOUNT, AccountKind.DEBIT_CARD -> AccountType.SAVINGS
        }
        val name = "${p.institution ?: if (type == AccountType.CREDIT_CARD) "Card" else "Account"} ••$mask"
        val id = accounts.add(
            Account(
                name = name, type = type, institution = p.institution, maskLast4 = mask,
                color = if (type == AccountType.CREDIT_CARD) "PINK" else "VIOLET",
                icon = if (type == AccountType.CREDIT_CARD) "credit_card" else "account_balance",
            ),
        )
        return accounts.get(id)
    }

    private fun detailOf(p: ParsedSms) = when {
        p.kind == SmsKind.CHARGE -> TxnDetail.CHARGE
        p.kind == SmsKind.CASH_DEPOSIT -> TxnDetail.CASH_DEPOSIT
        p.kind == SmsKind.INTEREST -> TxnDetail.INTEREST
        else -> when (p.channel) {
            Channel.UPI -> TxnDetail.UPI
            Channel.CARD -> TxnDetail.CARD
            Channel.ATM -> TxnDetail.ATM
            Channel.NEFT_IMPS_RTGS -> TxnDetail.NEFT_IMPS_RTGS
            Channel.OTHER -> TxnDetail.OTHER
        }
    }

    private fun methodOf(p: ParsedSms) = when {
        p.accountKind == AccountKind.CREDIT_CARD -> PaymentMethod.CREDIT_CARD
        p.channel == Channel.UPI -> PaymentMethod.UPI
        p.accountKind == AccountKind.DEBIT_CARD || p.channel == Channel.CARD || p.channel == Channel.ATM -> PaymentMethod.DEBIT_CARD
        p.channel == Channel.NEFT_IMPS_RTGS -> PaymentMethod.BANK_TRANSFER
        else -> PaymentMethod.OTHER
    }

    companion object {
        /** At or above this the transaction counts straight away; below it waits for the user. */
        const val CONFIDENT = 80
        val TRANSFER_WINDOW: Duration = Duration.ofMinutes(10)
        val REVERSAL_WINDOW: Duration = Duration.ofDays(7)
        private val TRANSFERABLE = setOf(SmsKind.SPEND, SmsKind.CREDIT)
    }
}

/**
 * Which SMS text Hisaab keeps. Messages that became transactions are kept, and so are bank messages the parser
 * turned down for a reason worth looking into (no amount, no direction, a failed or pending payment, a business
 * sender it doesn't know). OTPs, promotions and personal messages are never kept.
 */
object SmsTextPolicy {
    private val WORTH_KEEPING_FROM_BANKS = setOf(RejectReason.NO_AMOUNT, RejectReason.NO_DIRECTION, RejectReason.NOT_COMPLETED)

    /** Longest text kept. Bank alerts are a few hundred characters; a multi-part message is still well under this. */
    const val MAX_LENGTH = 2_000

    fun textToKeep(body: String, outcome: ParseOutcome, isBankSender: Boolean): String? = when (outcome) {
        is ParseOutcome.Parsed -> clean(body)
        is ParseOutcome.NotFinancial -> when (outcome.reason) {
            // Looked like a payment (amount and direction) from a business Hisaab doesn't know: a likely new bank.
            RejectReason.UNKNOWN_SENDER -> clean(body)
            in WORTH_KEEPING_FROM_BANKS -> if (isBankSender) clean(body) else null
            else -> null // OTP, promotional, personal
        }
    }

    fun clean(body: String): String? = body.trim().take(MAX_LENGTH).ifEmpty { null }
}
