package app.hisaab.parser

import java.math.BigDecimal
import java.time.DateTimeException
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** Field extractors used by the generic template and to fill gaps left by bank templates. Bodies are whitespace-normalised. */
object Extract {

    /** "1,23,456.50" → 12345650 paise. Null for malformed numbers or more than 2 decimals that aren't zeros. */
    fun amountToMinor(text: String): Long? {
        val cleaned = text.replace(",", "").trim().trimEnd('.')
        if (cleaned.isEmpty() || !cleaned.all { it.isDigit() || it == '.' } || cleaned.count { it == '.' } > 1) return null
        return try {
            val v = BigDecimal(cleaned).stripTrailingZeros()
            if (v.scale() > 2) null else v.movePointRight(2).longValueExact().takeIf { it > 0 }
        } catch (e: ArithmeticException) {
            null
        } catch (e: NumberFormatException) {
            null
        }
    }

    private val MONEY = Regex("""(?i)(?:rs\.?|inr|₹)\s*([0-9][0-9,]*(?:\.[0-9]+)?)""")
    private val BALANCE_CONTEXT = Regex("""(?i)(bal|balance|limit|lmt|avl|available|outstanding|due)[^0-9]{0,18}$""")

    internal data class Amounts(val amountMinor: Long?, val balanceMinor: Long?)

    /** First money amount that isn't a balance/limit is the transaction amount. */
    internal fun amounts(body: String): Amounts {
        var amount: Long? = null
        var balance: Long? = null
        for (m in MONEY.findAll(body)) {
            val value = amountToMinor(m.groupValues[1]) ?: continue
            val before = body.substring(maxOf(0, m.range.first - 24), m.range.first)
            if (BALANCE_CONTEXT.containsMatchIn(before)) {
                if (balance == null) balance = value
            } else if (amount == null) {
                amount = value
            }
        }
        return Amounts(amount, balance)
    }

    private val MASKS = listOf(
        Regex("""(?i)\b(?:a/c|ac|acct|account|card)\s*(?:no\.?|number)?\s*(?:ending\s*(?:with|in)?\s*)?[\dx*]*?[x*]+\s*(\d{3,6})\b"""),
        Regex("""(?i)\bcard\s*(?:no\.?)?\s*ending\s*(?:with|in)?\s*(\d{4})\b"""),
        Regex("""(?i)\b[x*]{2,}(\d{3,6})\b"""),
        Regex("""(?i)\b(?:a/c|acct|account)\s*(?:no\.?)?\s*(\d{4})\b"""),
    )

    internal fun accountMask(body: String): String? =
        MASKS.firstNotNullOfOrNull { it.find(body)?.groupValues?.get(1) }?.takeLast(4)

    private val UPI_REF_PATTERNS = listOf(
        Regex("""(?i)upi[/:\s-]*(?:p2[ampm]|p2pm)?[/\s-]*(\d{12})\b"""),
        Regex("""(?i)\b(?:upi\s*)?(?:ref(?:erence)?|rrn|txn|trxn|transaction)\s*(?:no|id|number)?[\s.:#-]*(\d{12})\b"""),
        Regex("""(?i)\brefno\s*(\d{12})\b"""),
    )
    private val BANK_REF = Regex("""(?i)\b(?:ref(?:erence)?|txn|transaction|utr)\s*(?:no|id|number)?[\s.:#-]*([A-Z0-9]{6,22})\b""")

    fun upiRef(body: String): String? = UPI_REF_PATTERNS.firstNotNullOfOrNull { it.find(body)?.groupValues?.get(1) }

    internal fun bankRef(body: String, upiRef: String?): String? =
        BANK_REF.findAll(body).map { it.groupValues[1] }
            .firstOrNull { it != upiRef && it.any(Char::isDigit) && !it.equals("UPI", true) }

    // --- merchant ---

    private const val END = """(?=\s+(?:on|for|using|via|ref|refno|upi|txn|dt|date|at|avl|bal|if|not|credited|debited|has|is|was|\(|-\s)|[.;,(]|$)"""
    private const val NAME = """([A-Za-z0-9][A-Za-z0-9 &'._@*/-]{1,48}?)"""
    private val MERCHANT_PATTERNS = listOf(
        // A payee name in brackets after a VPA is the clearest name in the message: "to VPA rk12@okaxis (RAMESH KUMAR)".
        Regex("""(?i)[A-Za-z0-9._-]+@[A-Za-z0-9.]+\s*\(\s*([A-Za-z][A-Za-z0-9 &'.-]{1,40}?)\s*\)"""),
        Regex("""(?i)\binfo[:\s]*(?:upi/\w+/\d+/)?$NAME$END"""),
        Regex("""(?i)\bupi/p2[am]/\d+/([^/.\s][^/.]{1,40}?)(?:/|\.|$| not| avl)"""),
        Regex("""(?i)\b(?:spent|paid|purchase|txn|transaction)[^.]{0,40}?\bat\s+$NAME$END"""),
        Regex("""(?i)\b(?:trf to|transfer(?:red)? to|paid to|sent to|towards|to vpa|to)\s+(?:vpa\s+)?(?:mr\.?\s+|ms\.?\s+)?$NAME$END"""),
        Regex("""(?i)\b(?:from vpa|from|by)\s+(?:vpa\s+)?(?:mr\.?\s+|ms\.?\s+)?$NAME$END"""),
        Regex("""(?i)\bat\s+$NAME$END"""),
        Regex("""(?i);\s*$NAME\s+credited"""),
    )
    private val NOT_A_MERCHANT = Regex(
        """(?i)^(?:your|you|the|a/c|ac|acct|account|card|bank|neft|imps|rtgs|upi|cash|atm|self|own|rs|inr|date|xx\d*|\d+|[x*]+\d+)\b|\b(?:a/c|acct|account|bank a/c|card)\b|^[x*\d]+$""",
    )

    /** The footer most banks add ("Not you? SMS BLOCK…", "call 1800…") sometimes lands where a name should be. */
    private val FOOTER = Regex(
        """(?i)^(?:block|to block|sms|call|dial|report|dispute|click|visit|http|www|if not|not you|in case|customer care|helpline|for queries)\b|https?:|www\.""",
    )

    internal fun merchant(body: String): String? {
        for (p in MERCHANT_PATTERNS) {
            for (m in p.findAll(body)) {
                val candidate = cleanMerchant(m.groupValues[1]) ?: continue
                if (!NOT_A_MERCHANT.containsMatchIn(candidate) && !FOOTER.containsMatchIn(candidate)) return candidate
            }
        }
        return null
    }

    private val VPA = Regex("""^([A-Za-z0-9._-]+)@([A-Za-z0-9.]+)$""")
    private val VPA_WITH_NAME = Regex("""^[A-Za-z0-9._-]+@[A-Za-z0-9.]+\s*\(\s*([A-Za-z][^()]{1,40}?)\s*\)?$""")

    /** Tidies a raw merchant: VPA → readable name, "PAYTM*SHOP" → "Paytm Shop", shouting → title case. */
    fun cleanMerchant(raw: String?): String? {
        var s = raw?.trim()?.trim('.', ',', ';', ':', '-', '/', ' ') ?: return null
        s = s.removePrefix("VPA ").removePrefix("vpa ")
        VPA_WITH_NAME.matchEntire(s)?.let { s = it.groupValues[1].trim() }
        VPA.matchEntire(s)?.let { vpa ->
            val local = vpa.groupValues[1]
            val letters = local.count(Char::isLetter)
            // Phone-number VPAs ("9876543210@ybl") say nothing useful about the payee: keep them whole.
            s = if (letters >= 3 && letters * 2 >= local.length) local.replace('.', ' ').replace('_', ' ').replace('-', ' ') else s
        }
        // Card and gateway descriptors put the gateway first: "RAZORPAY*SWIGGY", "PAYU*ZOMATO". The shop is what matters.
        GATEWAY_PREFIX.find(s)?.let { m -> if (m.range.last + 1 < s.length) s = s.substring(m.range.last + 1) }
        s = s.replace('*', ' ').replace(Regex("""\s+"""), " ").trim()
        s = tidyTail(s)
        if (s.length < 2) return null
        if (s.all { !it.isLetter() || it.isUpperCase() } || s.all { !it.isLetter() || it.isLowerCase() }) {
            if (!s.contains('@')) s = s.lowercase().split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
        }
        return s.take(40).trim()
    }

    private val GATEWAY_PREFIX =
        Regex("""(?i)^(?:razorpay|rzp|payu|pyu|ccavenue|billdesk|cashfree|paytm|pinelabs|juspay|instamojo|phonepe|bharatpe)\s*\*\s*""")

    /** Legal suffixes say nothing about the shop: "Bundl Technologies Pvt Ltd" → "Bundl Technologies". */
    private val LEGAL_SUFFIX = Regex("""(?i)[\s,]+(?:pvt\.?\s*ltd\.?|private\s+limited|pvt\.?|ltd\.?|limited|llp|inc\.?|opc|corp\.?)$""")

    /** Reference numbers or dates stuck to the end of a name: "SWIGGY 88123456", "ZOMATO 07-11-26". */
    private val TRAILING_NOISE = Regex("""(?i)\s+(?:\d{6,}|\d{1,2}[-/.]\d{1,2}[-/.]\d{2,4}|ref\s*no\.?\s*\S*)$""")

    /** Card terminals end with a country code: "STARBUCKS PUNE IN". Only dropped after two or more other words. */
    private val COUNTRY_TAIL = Regex("""(?i)^(\S+\s+\S+.*?)\s+(?:in|ind)$""")

    private fun tidyTail(name: String): String {
        var s = name
        repeat(3) {
            val before = s
            s = s.replace(TRAILING_NOISE, "").replace(LEGAL_SUFFIX, "").trim().trimEnd('.', ',', '-', ' ')
            COUNTRY_TAIL.matchEntire(s)?.let { s = it.groupValues[1] }
            if (s == before) return s
        }
        return s
    }

    // --- dates ---

    private val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
    private val ISO_DATE = Regex("""\b(\d{4})[-:/](\d{2})[-:/](\d{2})\b""")
    private val NUM_DATE = Regex("""\b(\d{1,2})[-/.](\d{1,2})[-/.](\d{2,4})\b""")
    private val NAME_DATE = Regex("""(?i)\b(\d{1,2})[- ]?(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*[- ,]*(\d{2,4})\b""")
    private val TIME = Regex("""(?i)\b(\d{1,2}):(\d{2})(?::(\d{2}))?\s*(am|pm)?\b""")

    data class DateTimeParts(val date: LocalDate?, val time: LocalTime?)

    fun dateTime(body: String): DateTimeParts {
        val date = ISO_DATE.find(body)?.let { m -> date(m.groupValues[1], m.groupValues[2], m.groupValues[3]) }
            ?: NAME_DATE.find(body)?.let { m -> date(m.groupValues[3], (MONTHS.indexOf(m.groupValues[2].lowercase()) + 1).toString(), m.groupValues[1]) }
            ?: NUM_DATE.find(body)?.let { m -> date(m.groupValues[3], m.groupValues[2], m.groupValues[1]) }
        // Times like "2026:11:07" are dates, not times: only accept a time with a valid hour/minute after removing dates.
        val withoutDates = body.replace(ISO_DATE, " ")
        val time = TIME.findAll(withoutDates).firstNotNullOfOrNull { m ->
            var h = m.groupValues[1].toInt()
            val min = m.groupValues[2].toInt()
            val sec = m.groupValues[3].toIntOrNull() ?: 0
            when (m.groupValues[4].lowercase()) {
                "pm" -> if (h < 12) h += 12
                "am" -> if (h == 12) h = 0
            }
            if (h in 0..23 && min in 0..59 && sec in 0..59) LocalTime.of(h, min, sec) else null
        }
        return DateTimeParts(date, time)
    }

    private fun date(y: String, m: String, d: String): LocalDate? {
        val year = y.toInt().let { if (y.length == 2) 2000 + it else it }
        return try {
            LocalDate.of(year, m.toInt(), d.toInt())
        } catch (e: DateTimeException) {
            null
        }
    }

    /**
     * When it happened. The received time is used unless the SMS clearly names another recent day
     * (alerts can arrive late, and inbox scans/backups replay old messages).
     */
    internal fun occurredAt(parts: DateTimeParts, receivedAtMillis: Long, zone: ZoneId): Long {
        val received = java.time.Instant.ofEpochMilli(receivedAtMillis).atZone(zone)
        val date = parts.date ?: return receivedAtMillis
        if (date.isAfter(received.toLocalDate()) || date.isBefore(received.toLocalDate().minusDays(35))) return receivedAtMillis
        val time = parts.time
        if (time == null) {
            return if (date == received.toLocalDate()) receivedAtMillis else LocalDateTime.of(date, LocalTime.NOON).atZone(zone).toInstant().toEpochMilli()
        }
        val at = LocalDateTime.of(date, time).atZone(zone)
        return if (at.isAfter(received.plusMinutes(5))) receivedAtMillis else at.toInstant().toEpochMilli()
    }
}
