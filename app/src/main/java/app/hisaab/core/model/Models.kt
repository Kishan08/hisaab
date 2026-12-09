package app.hisaab.core.model

import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId

data class Transaction(
    val id: Long = 0,
    val type: TxnType,
    val detail: TxnDetail = TxnDetail.OTHER,
    val amount: Money,
    val currency: String = MoneyFormat.DEFAULT_CURRENCY,
    val categoryId: Long?,
    val accountId: Long? = null,
    val toAccountId: Long? = null,
    val paymentMethod: PaymentMethod = PaymentMethod.OTHER,
    val merchant: String? = null,
    val description: String? = null,
    val notes: String? = null,
    val occurredAt: Instant,
    val zoneId: ZoneId,
    /** Month the amount is reported in. Usually the month of [occurredAt]; income can be moved to the next month. */
    val attributedMonth: YearMonth = YearMonth.from(occurredAt.atZone(zoneId)),
    val source: TxnSource = TxnSource.MANUAL,
    val status: TxnStatus = TxnStatus.VERIFIED,
    /** 0–100, set for SMS-detected transactions only. */
    val confidence: Int? = null,
    val upiRef: String? = null,
    val bankRef: String? = null,
    /** SHA-256 of the normalised sender + body; links to the stored message in sms_log. */
    val smsFingerprint: String? = null,
    val smsSender: String? = null,
    val linkedTxnId: Long? = null,
    val createdAt: Instant = Instant.EPOCH,
    val updatedAt: Instant = Instant.EPOCH,
    /** Optional [TxnGroup]. Independent of category, so analytics by category are unchanged. */
    val groupId: Long? = null,
    /** The [RecurringRule] that logged this row and the month it was logged for. */
    val recurringRuleId: Long? = null,
    val recurringMonth: YearMonth? = null,
    /**
     * Set while this row looks like a second copy of another (an auto-logged EMI and its bank SMS). Such a row is
     * held UNVERIFIED until the user merges the two or keeps both.
     */
    val duplicateOfId: Long? = null,
) {
    val isPendingDuplicate: Boolean get() = duplicateOfId != null && status == TxnStatus.UNVERIFIED
}

/** A user-made bucket of transactions, e.g. one shopping trip or one card bill. */
data class TxnGroup(
    val id: Long = 0,
    val name: String,
    /** Icon key resolved by the UI, same keys as [Category.icon]. */
    val icon: String,
    /** CategoryTone name. */
    val color: String,
    val isArchived: Boolean = false,
    val sortOrder: Int = 0,
    val createdAt: Instant = Instant.EPOCH,
)

enum class TxnValidationError {
    AMOUNT_NOT_POSITIVE,
    CATEGORY_REQUIRED,
    CATEGORY_NOT_FOUND,
    CATEGORY_KIND_MISMATCH,
    TRANSFER_NEEDS_TWO_ACCOUNTS,
    TRANSFER_SAME_ACCOUNT,
    TRANSFER_HAS_CATEGORY,
    TO_ACCOUNT_ONLY_FOR_TRANSFER,
    GROUP_NOT_FOUND,
    CONFIDENCE_OUT_OF_RANGE,
}

class InvalidTransactionException(val errors: List<TxnValidationError>) :
    IllegalArgumentException("Invalid transaction: $errors")

/** Checks that don't need the database. Category existence/kind is checked by the repository. */
fun Transaction.validate(): List<TxnValidationError> = buildList {
    if (!amount.isPositive) add(TxnValidationError.AMOUNT_NOT_POSITIVE)
    if (confidence != null && confidence !in 0..100) add(TxnValidationError.CONFIDENCE_OUT_OF_RANGE)
    when (type) {
        TxnType.TRANSFER -> {
            if (accountId == null || toAccountId == null) add(TxnValidationError.TRANSFER_NEEDS_TWO_ACCOUNTS)
            else if (accountId == toAccountId) add(TxnValidationError.TRANSFER_SAME_ACCOUNT)
            if (categoryId != null) add(TxnValidationError.TRANSFER_HAS_CATEGORY)
        }
        TxnType.EXCLUDED -> {
            if (toAccountId != null) add(TxnValidationError.TO_ACCOUNT_ONLY_FOR_TRANSFER)
        }
        TxnType.EXPENSE, TxnType.INCOME, TxnType.REFUND -> {
            if (categoryId == null) add(TxnValidationError.CATEGORY_REQUIRED)
            if (toAccountId != null) add(TxnValidationError.TO_ACCOUNT_ONLY_FOR_TRANSFER)
        }
    }
}

/** Kind of category a transaction type must use, or null when any/no category is allowed. */
fun TxnType.requiredCategoryKind(): CategoryKind? = when (this) {
    TxnType.EXPENSE, TxnType.REFUND -> CategoryKind.EXPENSE
    TxnType.INCOME -> CategoryKind.INCOME
    TxnType.TRANSFER, TxnType.EXCLUDED -> null
}

data class Category(
    val id: Long = 0,
    val name: String,
    val kind: CategoryKind,
    val parentId: Long? = null,
    /** Icon key resolved by the UI (e.g. "restaurant"). */
    val icon: String,
    /** CategoryTone name from the design system (e.g. "ORANGE"). */
    val color: String,
    val isDefault: Boolean = false,
    val isArchived: Boolean = false,
    val sortOrder: Int = 0,
    /** Money put aside (SIP, PPF), not spent: kept out of spending totals. Subcategories follow their parent. */
    val isInvestment: Boolean = false,
)

/** Ids of investment categories and their subcategories: money put aside, kept out of spending. */
fun List<Category>.investmentIds(): Set<Long> {
    val roots = filter { it.isInvestment && it.parentId == null }.map { it.id }.toSet()
    return filter { it.id in roots || it.parentId in roots }.map { it.id }.toSet()
}

data class Account(
    val id: Long = 0,
    val name: String,
    val type: AccountType,
    val institution: String? = null,
    /** Last 4 characters of the account/card number only. The full number is never stored. */
    val maskLast4: String? = null,
    val openingBalance: Money = Money.ZERO,
    val openingBalanceDate: Instant? = null,
    val currency: String = MoneyFormat.DEFAULT_CURRENCY,
    val color: String = "VIOLET",
    val icon: String = "account_balance",
    val isArchived: Boolean = false,
)

data class AccountBalance(val accountId: Long, val balance: Money)

data class MerchantRule(
    val id: Long = 0,
    /** Normalised with [app.hisaab.domain.merchant.MerchantNormalizer], except REGEX patterns. */
    val pattern: String,
    val matchType: MatchType,
    val categoryId: Long,
    val displayName: String? = null,
    val origin: RuleOrigin,
    val priority: Int = 0,
    val hitCount: Int = 0,
)
