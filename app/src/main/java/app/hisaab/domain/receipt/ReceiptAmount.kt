package app.hisaab.domain.receipt

import app.hisaab.core.model.Money
import app.hisaab.domain.receipt.ReceiptRows.Row
import app.hisaab.parser.Extract
import kotlin.math.abs

/** Finds the amount paid among all the numbers on a receipt. */
internal object ReceiptAmount {

    /** A number that may be money. [alternate] is the other reading when a "₹" may have been misread as a digit. */
    data class Figure(val minor: Long, val alternate: Long?, val doubtful: Boolean, val label: String, val currency: Boolean, val money: Boolean, val height: Int)

    private val FIGURE = Regex("""(?<![\d.,/A-Za-z@#-])(?<!\d:)(\d[\d,]*(?:\.\d{1,2})?)(?![\d/:%A-Za-z@-]|[.,]\d)""")
    private val FINAL_TOTAL = Regex(
        """(?i)grand\s*tot|(?:net|total|bill(?:ed)?|invoice|amount|amt|bal(?:ance)?)\.?\s*(?:payable|due)|net\W{0,3}(?:am(?:oun)?t|amout|total)|(?:bill(?:ed)?|invoice|total|final)\s*(?:am(?:oun)?t|value|total)|(?:am(?:oun)?t|total)\W{0,3}paid|total\s*round(?:ed)?|you\s*paid|to\s*pay\b""",
    )
    private val TOTAL = Regex("""(?i)\btotal""")
    private val PAID = Regex("""(?i)\b(?:paid|debited)\b""")

    /** Too common on its own (column headings, tax lines) to trust without a "₹" on the number. */
    private val AMOUNT = Regex("""(?i)\b(?:amount|amt)\b""")
    /** "Amount: 500.00" with nothing else in the label. "Ant" and "mount" are common misreadings. */
    private val JUST_AMOUNT = Regex("""(?i)^\W*(?:a?mount|amt|ant)\W*(?:rs\W*)?$""")
    private val GROSS = Regex("""(?i)\bgross\s*am(?:oun)?t""")
    private val TAX_TABLE = Regex("""(?i)\b(?:gst|tax|vat)\s*(?:summary|code|analysis|break\s*-?up)""")
    private val HANDED_OVER = Regex("""(?i)\bcash\b""")
    private val ROUNDING = Regex("""(?i)\bround(?:ing|\W{0,2}off|\s*am)""")
    private val NOT_THE_TOTAL = Regex(
        """(?i)sub\W{0,2}tot|(?:c|s|i|ut)gst|\bgst|\btax|\bvat\b|cess|disc|sav(?:ed|ing)|change|tender|cash\s*(?:rec|given)|round(?:ing|\W{0,2}off|\s*am)|qty|quantity|items?\b|\bmrp\b|\brate\b|points?|before|\bcr\W{0,2}note|previous|opening|closing|outstanding|wallet\s*bal|avl|available|delivery|packing|service\s*ch|\btip\b""",
    )
    private val INCLUDES_TAX = Regex("""(?i)\bincl(?:uding|usive)?\b\W*(?:of\s*)?(?:all\s*)?(?:gst|tax(?:es)?|vat)""")
    /** What follows a number that counts days or things, or is part of a date: "payable within 7 days". */
    private val COUNTED = Regex("""(?i)^\s*(?:days?|weeks?|months?|hours?|hrs?|pcs|pieces|nos|items?|units?|(?:jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*)\b""")
    private const val STRONG = 100
    private const val TOTAL_SCORE = 80
    private const val TABLE_TOTAL = 75
    private const val PROMINENT = 90

    /** Large print with neither "₹" nor decimals may be a logo or a year, so it's only offered. */
    private const val BARE_PROMINENT = 65
    private const val LIKELY = 60

    /** The amount paid, or null when that is doubtful, and the other likely amounts. */
    fun find(rows: List<Row>): Pair<Money?, List<Money>> {
        val textHeight = rows.flatMap { it.parts }.map { it.height }.sorted().let { it[it.size / 2] }
        data class Scored(val figure: Figure, val score: Int, val row: Int)

        // Below this heading, "Total" adds up the tax table and not the bill.
        val taxTable = rows.indexOfFirst { TAX_TABLE.containsMatchIn(it.text) }.let { if (it < 0) rows.size else it }
        val scored = rows.flatMapIndexed { i, row ->
            val figures = withoutCounts(figures(row))
            figures.map { f ->
                // A plain number under a heading is too often a code or a count.
                val label = f.label.ifBlank { if (f.money) labelAbove(rows, i, row) else "" }
                val prominent = f.height * 10 >= textHeight * (if (f.currency) 15 else 17) && row.texts.size == 1
                // Several numbers after one "Total" are the foot of a table, such as a tax summary.
                val table = i > taxTable || figures.count { it.label == f.label } > 1
                val base = labelScore(label, f.currency).let { if (table && it == TOTAL_SCORE) TABLE_TOTAL else it }
                // Payment apps print the amount far larger than everything else, with no label at all.
                val score = when {
                    base < 0 -> -1
                    base >= TABLE_TOTAL -> maxOf(base, if (prominent && f.money) PROMINENT else 0)
                    prominent -> if (f.money) PROMINENT else BARE_PROMINENT
                    f.money -> base + 10
                    else -> -1
                }
                Scored(f, score, i)
            }
        }

        // The real total is at the bottom of the totals, so the lowest wins among equals.
        val ranked = scored.sortedWith(compareByDescending<Scored> { it.score }.thenByDescending { it.row }.thenByDescending { it.figure.minor })
        val best = ranked.firstOrNull()?.takeIf { it.score >= LIKELY }
        if (best == null) {
            // Nothing says which one is the total. The largest is the best guess, but only a guess.
            val guesses = scored.map { it.figure }.filter { it.money }.map { it.minor }.distinct().sortedDescending().take(MAX_OPTIONS)
            return null to guesses.map(::Money)
        }
        // Rows printing the same value elsewhere (e.g. "Paid by UPI 283.50") settle a doubtful reading.
        val others = scored.filter { it !== best }.map { it.figure }.filter { !it.doubtful }.map { it.minor }.toSet()
        val f = best.figure
        // A bill's total is at least as large as anything on it, so a larger number casts doubt on a vague label.
        val outweighed = best.score < TABLE_TOTAL && scored.any { it.score >= 0 && it.figure.money && it.figure.minor > f.minor && !HANDED_OVER.containsMatchIn(it.figure.label) }
        val rounded = roundedAfter(rows, best.row, f.minor)
        val chosen = when {
            outweighed -> null
            rounded != null -> rounded
            f.alternate != null && f.alternate in others && f.minor !in others -> f.alternate
            (f.doubtful || best.score == BARE_PROMINENT) && f.minor !in others -> null
            else -> f.minor
        }
        val rivals = ranked.filter { it.score == best.score }.map { it.figure.minor }
        val larger = if (outweighed) scored.map { it.figure }.filter { it.money && it.minor > f.minor }.map { it.minor }.sortedDescending() else emptyList()
        val options = (listOf(f.minor) + listOfNotNull(f.alternate) + rivals + larger).distinct().filter { it != chosen }.take(MAX_OPTIONS)
        return chosen?.let(::Money) to options.map(::Money)
    }

    /** Some shops print "Total 60.31, Rounding -0.01" and only then what was paid, often without a label. */
    private fun roundedAfter(rows: List<Row>, total: Int, minor: Long): Long? {
        val rounding = (total + 1..minOf(total + 2, rows.lastIndex)).firstOrNull { ROUNDING.containsMatchIn(rows[it].text) } ?: return null
        return (rounding + 1..minOf(rounding + 2, rows.lastIndex)).flatMap { figures(rows[it]) }
            .firstOrNull { it.money && it.minor != minor && abs(it.minor - minor) < 100 }?.minor
    }

    /** How surely this label names the amount paid; -1 when it names something else, such as tax or change. */
    private fun labelScore(label: String, currency: Boolean): Int {
        val text = label.replace(INCLUDES_TAX, " ")
        val other = NOT_THE_TOTAL.findAll(text).lastOrNull()?.range?.last ?: -1
        val final = FINAL_TOTAL.findAll(text).lastOrNull()?.range?.last ?: -1
        return when {
            // The words nearest the number count: "Cr. Note  Net Amt. 776.00".
            final > other -> STRONG
            other >= 0 -> -1
            TOTAL.containsMatchIn(text) -> TOTAL_SCORE
            PAID.containsMatchIn(text) || GROSS.containsMatchIn(text) || JUST_AMOUNT.matches(text) || (currency && AMOUNT.containsMatchIn(text)) -> LIKELY
            else -> 0
        }
    }

    private const val MAX_OPTIONS = 3

    /** Each number with the words between it and the number before it: "CGST 41.58 Net Amt 776.00". */
    fun figures(row: Row): List<Figure> {
        val out = mutableListOf<Figure>()
        var rowLabel = ""
        row.parts.forEachIndexed { p, part ->
            val text = row.texts[p]
            val asRead = ReceiptRows.restored(part, part.rupees.filter { it.sign == RupeeSign.BEFORE })
            var end = 0
            for (m in FIGURE.findAll(text)) {
                val between = text.substring(end, m.range.first)
                end = m.range.last + 1
                if (isLabel(between)) rowLabel = between
                val digits = m.groupValues[1]
                val unit = COUNTED.find(text.substring(end))
                if (unit != null) {
                    end += unit.value.length // The label before it still names the next number: "Total 5 items 340.00".
                    continue
                }
                val minor = Extract.amountToMinor(digits) ?: continue
                val currency = between.trimEnd().endsWith('₹')
                // Long plain numbers are phone, bill or reference numbers.
                if (!currency && '.' !in digits && ',' !in digits && digits.length > 6) continue
                // So are pump meter readings such as 07650346902.58.
                if (!currency && digits.substringBefore('.').count(Char::isDigit) > 8) continue
                val alternate = if (currency) misreadAmount(asRead, digits) else null
                out += Figure(
                    minor = minor,
                    alternate = alternate?.takeIf { it != minor },
                    doubtful = alternate != null && part.rupees.any { it.sign == RupeeSign.MAYBE_REPLACED },
                    label = rowLabel,
                    currency = currency,
                    money = currency || Regex("""\.\d{2}$""").containsMatchIn(digits),
                    height = part.height,
                )
            }
            text.substring(end).takeIf(::isLabel)?.let { rowLabel = it }
        }
        return out
    }

    /** "Total 5 340.00" is five items for 340: a plain number sharing its label with an amount, or a larger number, is a count. */
    private fun withoutCounts(figures: List<Figure>): List<Figure> = figures.filter { f ->
        f.money || figures.none { it.label == f.label && (it.money || it.minor > f.minor) }
    }

    /** Not a stray letter or a currency code between the label and its number. */
    private fun isLabel(text: String) = text.count(Char::isLetter) >= 3

    /** The amount as the recogniser wrote it, if it put a digit where [digits] has its "₹". */
    private fun misreadAmount(asRead: String, digits: String): Long? =
        FIGURE.findAll(asRead).map { it.groupValues[1] }
            .firstOrNull { it.length == digits.length + 1 && it.endsWith(digits) }
            ?.let(Extract::amountToMinor)

    /** "Amount paid" with its value on the next line. Table headings (several per row) don't count. */
    private fun labelAbove(rows: List<Row>, index: Int, row: Row): String {
        val above = rows.getOrNull(index - 1) ?: return ""
        val close = row.centre - above.centre < 4 * maxOf(row.height, above.height)
        return if (close && above.parts.size == 1 && row.parts.size == 1 && above.text.none(Char::isDigit)) above.text else ""
    }
}
