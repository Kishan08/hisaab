package app.hisaab.core.model

// These enums are stored in the database by NAME. Never rename or remove a constant without a migration.

/** Drives analytics: only EXPENSE (minus REFUND) counts as spend and only INCOME counts as income. */
enum class TxnType { EXPENSE, INCOME, REFUND, TRANSFER, EXCLUDED }

enum class TxnDetail { UPI, CARD, ATM, NEFT_IMPS_RTGS, CASH_DEPOSIT, INTEREST, CHARGE, REVERSAL, FAILED, OTHER }

enum class PaymentMethod { UPI, DEBIT_CARD, CREDIT_CARD, CASH, BANK_TRANSFER, OTHER }

/** RECURRING rows were logged automatically from a [RecurringRule]. */
enum class TxnSource { SMS, MANUAL, IMPORT, BACKUP, RECURRING }

/** UNVERIFIED rows are excluded from every total until the user confirms them. */
enum class TxnStatus { VERIFIED, UNVERIFIED, IGNORED }

enum class AccountType { SAVINGS, CURRENT, CREDIT_CARD, CASH, WALLET, OTHER }

enum class CategoryKind { EXPENSE, INCOME }

enum class MatchType { EXACT, PREFIX, CONTAINS, REGEX }

/** Higher-priority origins win when several merchant rules match: USER > LEARNED > BUILT_IN. */
enum class RuleOrigin { USER, LEARNED, BUILT_IN }

enum class SmsParseResult { PARSED, NOT_FINANCIAL, FAILED, DUPLICATE }
