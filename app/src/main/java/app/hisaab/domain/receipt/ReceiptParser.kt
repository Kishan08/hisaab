package app.hisaab.domain.receipt

import app.hisaab.core.model.PaymentMethod
import app.hisaab.domain.receipt.ReceiptRows.Row
import app.hisaab.parser.Extract
import java.time.LocalDate
import java.time.LocalTime

/** Turns recognised text from a bill or a payment-app screen into a [ReceiptDraft]. Pure heuristics, no Android. */
object ReceiptParser {

    fun parse(lines: List<OcrLine>, today: LocalDate): ReceiptDraft {
        val rows = ReceiptRows.of(lines)
        if (rows.isEmpty()) return ReceiptDraft()
        val texts = rows.map { it.text }
        val (amount, options) = ReceiptAmount.find(rows)
        val (date, time) = dateTime(texts, today)
        val method = paymentMethod(texts)
        val items = ReceiptItems.find(rows, amount, options)
        return ReceiptDraft(
            // Items that add up to one of the possible amounts settle which one it is.
            amount = amount ?: items.total,
            amountOptions = options.filter { it != (amount ?: items.total) },
            lines = items.lines,
            date = date,
            time = time,
            merchant = merchant(rows),
            paymentMethod = method,
            someCard = method == null && texts.any(PAID_BY_CARD::containsMatchIn),
            upiRef = upiRef(texts),
            warning = warning(texts),
        )
    }

    // --- date and time ---

    private val MONTH_FIRST = Regex("""(?i)\b(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*\.?\s*(\d{1,2})(?:st|nd|rd|th)?\s*(?:,\s*(\d{4})|['’]\s*(\d{2}))\b""")
    private val ORDINAL = Regex("""(?i)(?<=\d)(?:st|nd|rd|th)\b""")
    private val APOSTROPHE_YEAR = Regex("""['’](?=\d{2}\b)""")
    private val OTHER_DATE = Regex("""(?i)\b(?:due|exp(?:iry|ires)?|valid|mfg|mfd|dob|delivery|validity)\b""")

    private fun dateTime(texts: List<String>, today: LocalDate): Pair<LocalDate?, LocalTime?> {
        val parts = texts.map { row ->
            // Not a "$1" pattern: Android 8 writes "null" for a group that didn't match.
            val s = row.replace(MONTH_FIRST) { m -> m.groupValues.let { (_, month, day, year, shortYear) -> "$day $month $year$shortYear " } }.replace(ORDINAL, "").replace(APOSTROPHE_YEAR, "")
            // A date in the future or long ago is a misreading or another kind of date.
            val date = Extract.dateTime(billDatePart(s)).date?.takeIf { !it.isAfter(today) && it.isAfter(today.minusYears(MAX_AGE_YEARS)) }
            Extract.dateTime(s).copy(date = date)
        }
        val at = parts.indices.filter { parts[it].date != null }
            .minByOrNull { if (Regex("""(?i)\b(?:date|dt|dated)\b""").containsMatchIn(texts[it])) it - texts.size else it }
            ?: return null to null
        // Opening hours are times too, so only a time next to the date or labelled as one counts.
        val time = texts.firstNotNullOfOrNull { row -> TIME_LABEL.find(row)?.let { Extract.dateTime(row.substring(it.range.last + 1)).time } }
            ?: parts[at].time
            ?: listOf(at + 1, at - 1).firstNotNullOfOrNull { parts.getOrNull(it)?.time }
            // Only a till prints seconds.
            ?: parts.indices.firstOrNull { WITH_SECONDS.containsMatchIn(texts[it]) }?.let { parts[it].time }
        return parts[at].date to time?.withSecond(0)
    }

    private val TIME_LABEL = Regex("""(?i)\btime\b""")
    private val WITH_SECONDS = Regex("""\b\d{1,2}:\d{2}:\d{2}\b""")
    private val BILL_DATE = Regex("""(?i)\b(?:invoice|inv|bill)\W*(?:date|dt)\b""")

    /** The row without a due or expiry date printed beside the bill's own. */
    private fun billDatePart(row: String): String {
        val other = OTHER_DATE.find(row)?.range?.first ?: return row
        val own = BILL_DATE.find(row, other)?.range?.first ?: return row.substring(0, other)
        return row.substring(own)
    }

    private const val MAX_AGE_YEARS = 10L

    // --- merchant ---

    private val PAYEE = Regex("""(?i)^(?:paid\s*to|payment\s*to|sent\s*to|money\s*sent\s*to|to|from|received\s*from|merchant(?:\s*name)?)\b\s*[:\-]?\s*(.*)$""")
    /** On a payment screen "To" is the shop; on a bill it's the customer. */
    private val TO_OR_FROM = Regex("""(?i)^(?:to|from)\b""")
    private val BILL = Regex("""(?i)\bgst|fssai|invoice|\bbill\s*(?:no|to)\b|\bqty\b""")
    private val NOT_A_NAME = Regex(
        """(?i)invoice|\breceipt|\bbill\b|\bmemo\b|gst|fssai|\bphone|\bph\b|\bmob|\btel\b|contact|e-?mail|www\.|\.com|\bdate\b|\btime\b|original|d?uplicate|\bcopy\b|welcome|\bcin\b|\bpan\b|\bfailed\b|\bpending\b|success|completed|\bpaid\b|payment|transaction|\btoken\b|\btable\b|^share|^home$|your\s*(?:account|a/c)|\bbank\b|bank$""",
    )

    private fun merchant(rows: List<Row>): String? {
        val isBill = rows.any { BILL.containsMatchIn(it.text) }
        rows.forEachIndexed { i, row ->
            val m = PAYEE.find(row.text) ?: return@forEachIndexed
            if (isBill && TO_OR_FROM.containsMatchIn(row.text)) return@forEachIndexed
            val name = m.groupValues[1].ifBlank { rows.getOrNull(i + 1)?.text.orEmpty() }
            nameIn(name)?.let { return it }
        }
        // On a bill the shop's name heads the page, usually in the largest letters.
        val heading = rows.take(HEADING_ROWS).flatMap { row ->
            phrases(row).mapNotNull { (height, text) -> nameIn(text)?.takeIf { !NOT_A_HEADING.containsMatchIn(text) }?.let { height to it } }
        }.let { all -> all.filter { (_, name) -> name.count(Char::isLetter) > 3 }.ifEmpty { all } } // Three letters are often a scrap of a logo.
        val largest = heading.maxOfOrNull { it.first } ?: return null
        return heading.first { it.first * 5 >= largest * 4 }.second
    }

    private const val HEADING_ROWS = 6

    /** Large print can arrive word by word, so words with an ordinary space between them are joined. */
    private fun phrases(row: Row): List<Pair<Int, String>> {
        val out = mutableListOf<Pair<Int, String>>()
        row.parts.forEachIndexed { i, part ->
            val gap = if (i == 0) Int.MAX_VALUE else part.left - row.parts[i - 1].right
            if (gap < part.height) out[out.lastIndex] = out.last().let { (h, text) -> maxOf(h, part.height) to "$text ${row.texts[i]}" }
            else out += part.height to row.texts[i]
        }
        return out
    }

    /** Address lines, "label: value" lines and codes. */
    private val NOT_A_HEADING = Regex(
        """(?i):|,.*\d|\d.*,|\d{5}|^\S*\d\S*\d\S*$|\b(?:road|rd|street|floor|nagar|opp|near|state|page|customer|cashier|subject\s*to|jurisdiction|since|estd?|parcel|dine\s*in|take\s*away|a\s*unit\s*of)\b""",
    )

    /** "M/s", "A/C" (air-conditioned) and an invoice number printed beside the name. */
    private val AROUND_NAME = Regex("""(?i)^m/s\.?\s+|\s+(?:non\s*)?a/c$|\s+inv(?:oice)?\.?\s*(?:no|date)\b.*$""")
    private val BRACKETED_PVT = Regex("""(?i)\s*\((?:p|pvt)\.?\)\s*""")

    private fun nameIn(text: String): String? {
        val t = text.trim().removeSurrounding("(", ")").trim('*', '"', ' ')
            .replace(AROUND_NAME, "").replace(BRACKETED_PVT, " Pvt ")
        val letters = t.count(Char::isLetter)
        if (letters < 3 || letters * 2 < t.length || NOT_A_NAME.containsMatchIn(t)) return null
        return Extract.cleanMerchant(t)
    }

    // --- payment method, reference, outcome ---

    private val METHODS = listOf(
        PaymentMethod.CREDIT_CARD to Regex("""(?i)credit\s*card"""),
        PaymentMethod.DEBIT_CARD to Regex("""(?i)debit\s*card"""),
        PaymentMethod.UPI to Regex("""(?i)\bupi\b|\bvpa\b|google\s*pay|\bg\s?pay\b|phone\s?pe|paytm|\bbhim\b|@(?:ok\w+|ybl|ibl|axl|paytm|upi|pt\w+)\b"""),
        PaymentMethod.BANK_TRANSFER to Regex("""(?i)\b(?:neft|imps|rtgs)\b(?!\s*(?:no|code|/|:))"""),
        PaymentMethod.CASH to Regex("""(?i)\bcash\b(?!\s*(?:memo|bill|back|counter))"""),
    )
    private val PAID_HOW = Regex("""(?i)\b(?:paid|payment|mode|tender(?:ed)?|pay\s*by|received)\b""")

    private val PAID_BY_CARD = Regex("""(?i)\b(?:paid|payment|mode|tender)\b.{0,20}\bcard\b|\bcard\s*type\b|\b(?:visa|rupay|master)\s*card\b""")

    /** A line about how it was paid beats a mention elsewhere, such as a "Pay by UPI" poster on a cash bill. */
    private fun paymentMethod(texts: List<String>): PaymentMethod? {
        fun find(among: List<String>) = METHODS.firstOrNull { (_, words) -> among.any(words::containsMatchIn) }?.first
        return find(texts.filter(PAID_HOW::containsMatchIn)) ?: find(texts)
    }

    private val UTR = Regex("""(?i)\butr\W*(?:no\.?|number)?\W*(\d{12})\b""")

    private fun upiRef(texts: List<String>): String? =
        (texts + texts.zipWithNext { a, b -> "$a $b" }).firstNotNullOfOrNull { Extract.upiRef(it) ?: UTR.find(it)?.groupValues?.get(1) }

    /** Only short lines: the small print of a paid bill also talks about failed payments. */
    private fun warning(texts: List<String>): ReceiptWarning? {
        val headlines = texts.filter { it.length <= 45 }
        return when {
            headlines.any(FAILED::containsMatchIn) -> ReceiptWarning.FAILED
            headlines.any(PENDING::containsMatchIn) -> ReceiptWarning.PENDING
            headlines.any(RECEIVED::containsMatchIn) -> ReceiptWarning.RECEIVED
            else -> null
        }
    }

    private val FAILED = Regex("""(?i)^\W*failed\b|(?:payment|transaction|transfer)\s*(?:has\s*|was\s*|is\s*)?(?:failed|declined|unsuccessful|cancelled)""")
    private val PENDING = Regex("""(?i)^\W*(?:pending|processing)\W*$|(?:payment|transaction|transfer)\s*(?:is\s*)?(?:pending|processing|in\s*progress)""")
    private val RECEIVED = Regex("""(?i)^\W*(?:received\s*from|from\s*:|money\s*received|payment\s*received\s*from|you\s*received)|credited\s*to\b""")
}
