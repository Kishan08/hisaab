package app.hisaab.parser

/** One received SMS. The body only ever lives in memory: callers must not persist or log it. */
class SmsMessage(val sender: String, val body: String, val receivedAtMillis: Long) {
    // Deliberately no data-class toString: it would put the body into logs and crash reports.
    override fun toString() = "SmsMessage(sender=$sender, receivedAt=$receivedAtMillis, body=<${body.length} chars>)"
}

enum class Direction { DEBIT, CREDIT }

/** What the money movement means. The app maps it to its own transaction type. */
enum class SmsKind {
    /** A payment or purchase. */
    SPEND,
    /** Money in with no clearer meaning: may be income, a refund from a friend, or a self-transfer. */
    CREDIT,
    SALARY,
    INTEREST,
    REFUND,
    /** An earlier debit was reversed: money came back and the original shouldn't count. */
    REVERSAL,
    /** The transaction didn't happen. */
    FAILED,
    ATM_WITHDRAWAL,
    CASH_DEPOSIT,
    /** Bank fees, penalties, GST on charges. */
    CHARGE,
}

enum class Channel { UPI, CARD, ATM, NEFT_IMPS_RTGS, OTHER }

enum class AccountKind { BANK_ACCOUNT, CREDIT_CARD, DEBIT_CARD, WALLET }

enum class Bank(val displayName: String, vararg val senderCodes: String) {
    SBI("SBI", "SBIINB", "SBIUPI", "SBMSMS", "CBSSBI", "ATMSBI", "SBIPSG", "SBYONO", "SBICRD", "SBICRM", "SBIBNK", "SBICARD"),
    HDFC("HDFC Bank", "HDFCBK", "HDFCBN", "HDFCCC", "HDFCBANK"),
    ICICI("ICICI Bank", "ICICIB", "ICICIT", "ICICIO", "ICIBNK", "ICICICC"),
    AXIS("Axis Bank", "AXISBK", "AXISMR", "AXISCC", "AXISBN"),
    KOTAK("Kotak Bank", "KOTAKB", "KOTAK", "KMBANK", "KOTAKM"),
    IDFC("IDFC FIRST Bank", "IDFCFB", "IDFCBK", "IDFCFIRST"),
    BOB("Bank of Baroda", "BOBTXN", "BOBSMS", "BARODA", "BOBCRD", "BOBCARD"),
    PNB("PNB", "PNBSMS", "PUNBNK", "PNBBNK"),
    YES("Yes Bank", "YESBNK", "YESBK", "YESBANK"),
    INDUSIND("IndusInd Bank", "INDUSB", "INDUSL", "IBLBNK"),
    PAYTM("Paytm Payments Bank", "PAYTMB", "IPAYTM", "PYTMBK"),
}

data class ParsedSms(
    val direction: Direction,
    val kind: SmsKind,
    val channel: Channel,
    /** In paise (minor units). Never a floating-point value. */
    val amountMinor: Long,
    val currency: String,
    val bank: Bank?,
    /** Bank or provider name for display/account matching; the bank's name, or a custom rule's name. */
    val institution: String?,
    /** Last 3–4 digits of the account or card. */
    val accountMask: String?,
    val accountKind: AccountKind,
    val merchant: String?,
    val upiRef: String?,
    val bankRef: String?,
    val balanceMinor: Long?,
    val occurredAtMillis: Long,
    /** 0–100: how sure the parser is about the extracted fields. */
    val confidence: Int,
    /** Which template matched, e.g. "hdfc.upi_sent", "generic" or "custom:3". */
    val templateId: String,
)

enum class RejectReason { PERSONAL_SENDER, UNKNOWN_SENDER, OTP, PROMOTIONAL, NOT_COMPLETED, NO_AMOUNT, NO_DIRECTION }

sealed interface ParseOutcome {
    data class Parsed(val sms: ParsedSms) : ParseOutcome
    data class NotFinancial(val reason: RejectReason) : ParseOutcome
}
