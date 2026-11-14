package app.hisaab.parser

/** Cheap checks that throw out OTPs, offers, reminders and requests before any extraction. */
internal object FinancialPrefilter {
    private val OTP = Regex("""(?i)\b(?:otp is|is your otp|otp for|otp to|one[- ]time password|verification code|is the otp|code is \d)""")
    private val PROMO = Regex(
        """(?i)\b(?:pre-?approved|apply now|limited period|avail now|get up ?to|eligible for|upgrade your|lucky|congratulations|win (?:a|up)|click here to (?:apply|claim)|offer valid|exclusive offer)""",
    )
    private val NOT_COMPLETED = Regex(
        """(?i)\b(?:will be (?:debited|credited|deducted)|is due|due on|due date|payment due|min(?:imum)?\.? (?:amt|amount) due|total (?:amt|amount) due|has requested|requested (?:money|rs|inr|payment)|collect request|to approve|request (?:of|for) rs|scheduled for|upcoming|reminder|is pending|on hold|been blocked)""",
    )

    fun reject(body: String): RejectReason? = when {
        OTP.containsMatchIn(body) -> RejectReason.OTP
        PROMO.containsMatchIn(body) -> RejectReason.PROMOTIONAL
        NOT_COMPLETED.containsMatchIn(body) -> RejectReason.NOT_COMPLETED
        else -> null
    }
}

internal object Classifier {
    private val DEBIT = Regex(
        """(?i)\b(?:debited|debit(?! card)|spent|paid|sent|withdrawn|withdrawal|purchase[ds]?|deducted|charged|used at|dr\.?(?=\s|$)|txn of)""",
    )
    private val CREDIT = Regex("""(?i)\b(?:credited|credit(?! card)|received|deposited|refund(?:ed)?|added to|cr\.?(?=\s|$))""")

    /** The verb that comes first describes the account owner's side ("debited ... and credited to VPA x"). */
    fun direction(body: String): Direction? {
        val d = DEBIT.find(body)?.range?.first
        val c = CREDIT.find(body)?.range?.first
        return when {
            d == null && c == null -> null
            d == null -> Direction.CREDIT
            c == null -> Direction.DEBIT
            d < c -> Direction.DEBIT
            else -> Direction.CREDIT
        }
    }

    private val FAILED = Regex("""(?i)\b(?:failed|declined|unsuccessful|not successful|could not be (?:processed|completed)|was rejected)""")
    private val REVERSAL = Regex("""(?i)\b(?:reversed|reversal|reverted|rolled back)""")
    private val REFUND = Regex("""(?i)\brefund""")
    private val SALARY = Regex("""(?i)\b(?:salary|sal cr|sal for|payroll)\b""")
    private val INTEREST = Regex("""(?i)\b(?:interest|int\.? (?:cr|paid|credited))\b""")
    private val ATM = Regex("""(?i)\b(?:atm|cash withdrawal|cash wdl|withdrawn at)\b""")
    private val CASH_DEPOSIT = Regex("""(?i)\b(?:cash deposit|cash dep|cdm|deposited in cash)\b""")
    private val CHARGE = Regex("""(?i)\b(?:charges?|fee|penalty|gst|annual fee|amc|levied)\b""")

    fun kind(body: String, direction: Direction): SmsKind = when {
        FAILED.containsMatchIn(body) -> SmsKind.FAILED
        REVERSAL.containsMatchIn(body) -> SmsKind.REVERSAL
        direction == Direction.CREDIT && REFUND.containsMatchIn(body) -> SmsKind.REFUND
        direction == Direction.CREDIT && SALARY.containsMatchIn(body) -> SmsKind.SALARY
        direction == Direction.CREDIT && INTEREST.containsMatchIn(body) -> SmsKind.INTEREST
        direction == Direction.CREDIT && CASH_DEPOSIT.containsMatchIn(body) -> SmsKind.CASH_DEPOSIT
        direction == Direction.DEBIT && ATM.containsMatchIn(body) -> SmsKind.ATM_WITHDRAWAL
        direction == Direction.DEBIT && CHARGE.containsMatchIn(body) && !Regex("(?i)\\b(?:at|to|vpa)\\b").containsMatchIn(body) -> SmsKind.CHARGE
        direction == Direction.DEBIT -> SmsKind.SPEND
        else -> SmsKind.CREDIT
    }

    private val UPI = Regex("""(?i)\b(?:upi|vpa)\b|@[a-z]{2,}\b""")
    private val NEFT = Regex("""(?i)\b(?:neft|imps|rtgs)\b""")
    private val CARD = Regex("""(?i)\b(?:card|pos)\b|\bspent\b""")

    fun channel(body: String, kind: SmsKind): Channel = when {
        kind == SmsKind.ATM_WITHDRAWAL -> Channel.ATM
        UPI.containsMatchIn(body) -> Channel.UPI
        NEFT.containsMatchIn(body) -> Channel.NEFT_IMPS_RTGS
        CARD.containsMatchIn(body) -> Channel.CARD
        else -> Channel.OTHER
    }

    fun accountKind(body: String): AccountKind {
        val b = body.lowercase()
        return when {
            "credit card" in b || "creditcard" in b -> AccountKind.CREDIT_CARD
            "wallet" in b -> AccountKind.WALLET
            "debit card" in b -> AccountKind.DEBIT_CARD
            else -> AccountKind.BANK_ACCOUNT
        }
    }
}
