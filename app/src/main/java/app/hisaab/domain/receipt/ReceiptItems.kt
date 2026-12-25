package app.hisaab.domain.receipt

import app.hisaab.core.model.BillLine
import app.hisaab.core.model.BillLineKind
import app.hisaab.core.model.Money
import app.hisaab.domain.receipt.ReceiptRows.Row
import app.hisaab.parser.Extract
import java.math.BigDecimal
import kotlin.math.abs

/** Reads what was bought: the rows between the column headings and the totals, then tax and other charges below them. */
internal object ReceiptItems {

    /** [total] is the amount the lines add up to, when they match one of the amounts printed as the total. */
    class Items(val lines: List<BillLine>, val total: Money?)

    private val NONE = Items(emptyList(), null)

    /** [amount] is the bill's total when that's certain; otherwise [options] are what it may be. */
    fun find(rows: List<Row>, amount: Money?, options: List<Money>): Items {
        val table = table(rows)
        val (bought, end, charges) = read(rows, table)
        // Without headings, a single price says no more than the total does.
        if (bought.isEmpty() || (table == null && bought.size == 1)) return NONE
        // A subtotal is among the options too, so only the largest can be settled by the items.
        // The amount paid is the rounded one when both are printed.
        val largest = options.maxOrNull()
        val total = amount ?: options.firstOrNull { it.minor % 100 == 0L && abs(largest!!.minor - it.minor) < MAX_ROUNDING } ?: largest
        val sum = bought.sumOf { it.amount.minor }
        val below = rows.drop(end)
        if (total != null) settle(sum, charges + withTwins(below.flatMap(::chargesBelow)), total.minor)?.let { return Items(bought + it, total) }
        // Without headings, rows with a price are only trusted when they add up.
        if (table == null) return NONE
        // An item was missed or misread. The charges printed above the total are still worth showing.
        val stated = below.takeWhile { row -> ReceiptAmount.figures(row).none { it.minor == total?.minor } }.flatMap(::chargesBelow)
        val fits = total != null && sum + (charges + stated).sumOf { it.minor } <= total.minor
        return Items(bought + if (fits) asLines(charges + stated) else asLines(charges), null)
    }

    // --- columns ---

    /** A word or number and where it is across the page, estimated from its place in the recognised text. */
    private class Piece(val text: String, val left: Int, val right: Int) {
        val centre get() = (left + right) / 2
    }

    private class Table(val row: Int, val nameLeft: Int, val taxCodes: Boolean, val numbered: Boolean, val quantityFirst: Boolean, val amount: Piece, val amountIsLast: Boolean)

    private val NAME_HEADING = Regex("""(?i)\b(?:item|desc|description?|descript\s*ion|part\s*iculars|name|product|goods|menu)""")
    private val COUNT_HEADING = Regex("""(?i)\b(?:[qoa]ty|quantity|quy|rate|hsn|mrp|unit)\b""")
    private val AMOUNT_HEADING = Regex("""(?i)(?<!gst )(?<!tax )\b(?:net\s*am\w*|a[mn]ou\w*|amt|total|value|pric\w|taxable)""")
    private val ROW_NUMBER_HEADING = Regex("""(?i)^\W*(?:#|s\W{0,2}(?:i|l|r|n|no)\b|no\.|5\.3)""")
    private val QUANTITY_FIRST = Regex("""(?i)^\W*[qo]ty""")

    private fun table(rows: List<Row>): Table? {
        rows.forEachIndexed { i, row ->
            val headings = row.parts.indices.map { Piece(row.texts[it], row.parts[it].left, row.parts[it].right) }
            val counts = headings.count { COUNT_HEADING.containsMatchIn(it.text) }
            val name = headings.firstNotNullOfOrNull { h -> NAME_HEADING.find(h.text)?.let { pieceOf(h, it.range) } }
                // The word itself may be misread, but not everything beside it.
                ?: headings.first().takeIf { counts > 0 && headings.size >= 4 && letters(it.text) >= 3 && !COUNT_HEADING.containsMatchIn(it.text) }
                ?: return@forEachIndexed
            val amount = headings.flatMap { h -> AMOUNT_HEADING.findAll(h.text).map { pieceOf(h, it.range) } }.lastOrNull() ?: return@forEachIndexed
            if (amount.left <= name.left || counts == 0) return@forEachIndexed
            val last = headings.last().right <= amount.right + row.height
            return Table(i, name.left, row.text.contains("HSN", ignoreCase = true), ROW_NUMBER_HEADING.containsMatchIn(row.text), QUANTITY_FIRST.containsMatchIn(row.text), amount, last)
        }
        return null
    }

    private fun pieceOf(whole: Piece, range: IntRange): Piece {
        val width = (whole.right - whole.left).toFloat() / whole.text.length.coerceAtLeast(1)
        return Piece(whole.text.substring(range), whole.left + (range.first * width).toInt(), whole.left + ((range.last + 1) * width).toInt())
    }

    // --- items ---

    private val NUMBER = Regex("""(?<![\w.,/:])-?₹?(\d[\d,]*(?:\.\d+)?)(?![\d/:%A-Za-z]|[.,-]\d)-?""")
    private val MONEY = Regex("""\.\d{2}$""")
    private val TOTALS = Regex(
        """(?i)^[\W\d]*(?:sub\W{0,2}\s*tot|tot(?:al)?\b|grand\W*tot|qty\s*:|item\(s\)|bill\s*(?:total|amount)|amount\s*(?:in|paid|payable)|amt\b|(?:c|s|i|ut)gst|gst\b|vat\b|service\s*(?:tax|ch)|sch\s*amt)""",
    )
    /** These begin totals, but names of things too: "Net Bag", "Round Neck Tee", "Cash Box". */
    private val MAYBE_TOTALS = Regex("""(?i)^[\W\d]*(?:gross|net\b|grand(?!m)|round|tax(?!i)|cash\b)""")
    private val TOTAL_WORDS = Regex("""(?i)gross|\bnet|grand|round\w*|\boff\b|tax\w*|\bcash\b|am(?:oun)?t|tot(?:al)?|pa(?:id|yable)|value|sales?\b""")

    /** [counted]: the row has a quantity and a rate that explain its amount, as items do and totals don't. */
    private fun isTotal(text: String, counted: Boolean) = TOTALS.containsMatchIn(text) ||
        MAYBE_TOTALS.containsMatchIn(text) && !(counted && letters(text.replace(TOTAL_WORDS, "")) >= 3)

    private val NOT_A_NAME = Regex("""(?i)^\W*(?:hsn|gst|sac|batch|exp|mrp|date|bill|table|token|cashier|phone|tel|qty|quantity|rs|rm|invoice|receipt|cash)\b.*""")

    private val NOT_IN_A_NAME = Regex("""(?i)hsn|\bphone\b|\bmob(?:ile)?\b|www\.|@\w+\.""")

    private fun letters(text: String) = text.count(Char::isLetter)

    private class Found(val items: List<BillLine>, val end: Int, val charges: List<Charge>) {
        operator fun component1() = items
        operator fun component2() = end
        operator fun component3() = charges
    }

    private fun read(rows: List<Row>, table: Table?): Found {
        val items = mutableListOf<BillLine>()
        val charges = mutableListOf<Charge>()
        // Text-only rows: more of the name above, or the whole name of a bill that prints the numbers below it.
        val waiting = mutableListOf<String>()
        var above = emptyList<String>()
        fun finishName() {
            val last = items.lastOrNull()
            if (last != null && waiting.isNotEmpty()) items[items.lastIndex] = last.copy(name = (listOf(last.name) + waiting.take(MORE_NAME_ROWS)).joinToString(" "))
            waiting.clear()
        }
        var i = (table?.row ?: -1) + 1
        while (i < rows.size) {
            val row = rows[i]
            val numbers = numbersIn(row)
            val amount = amountOf(numbers, row, table)
            val others = numbers.filter { amount != null && it !== amount && it.left < amount.left }
            val counted = amount != null && factors(others, minorOf(amount)) != null
            // Some bills print all their totals in one line: "G.Amt. 707.10 Ds.Amt. 14.14 CGST Amt. 41.58".
            val summary = !counted && DISCOUNT.containsMatchIn(row.text) && TAX.containsMatchIn(row.text)
            if (items.isNotEmpty() && (summary || row.texts.any { isTotal(it, counted) })) break
            val sum = items.sumOf { it.amount.minor }
            // A total whose label was misread.
            if (amount != null && items.size > 1 && minorOf(amount) == sum) break
            if (amount == null) {
                val near = table == null || abs(row.parts.first().left - table.nameLeft) < 4 * row.height
                // A row with a price is an item whose amount couldn't be read, not more of a name.
                val priced = numbers.any { MONEY.containsMatchIn(digits(it)) }
                if (near && !priced && letters(row.text) >= 2 && !NOT_A_NAME.matches(row.text) && !NOT_IN_A_NAME.containsMatchIn(row.text)) waiting += row.text
                i++
                continue
            }
            val off = takenOff(amount) ?: discountIn(row, amount, others)
            if (off != null || isZero(amount)) {
                finishName()
                off?.let(charges::add)
                i++
                continue
            }
            var name = nameIn(row, amount, table)
            if (letters(name) < 3) {
                // The numbers of a name printed above; a lone number is a total.
                // Without headings, the shop's address is above the first name; how many rows a name takes is only known
                // from the second item.
                if (items.isEmpty() && table == null) above = waiting.toList()
                if (items.size == 1 && above.isNotEmpty()) items[0] = items[0].copy(name = above.takeLast(waiting.size.coerceAtLeast(1)).first())
                name = (if (items.isEmpty() && table == null) waiting.takeLast(1) else waiting).firstOrNull().orEmpty()
                if (name.isEmpty() && items.isEmpty() && table != null) name = "Item"
                if (letters(name) >= 3 && others.isNotEmpty()) waiting.clear() else name = ""
            } else {
                finishName()
            }
            val minor = minorOf(amount)
            if (name.isNotEmpty() && !NOT_IN_A_NAME.containsMatchIn(name) && !isTotal(name, counted) && minor != null) {
                val quantity = quantityOf(others, name, minor, table)
                items += BillLine(name = quantity?.second ?: name, amount = Money(minor), quantityMilli = quantity?.first)
            }
            i++
        }
        if (table != null || items.size > 1) finishName()
        return Found(items.map { it.copy(name = tidyName(it.name)) }, i, charges)
    }

    private fun numbersIn(row: Row): List<Piece> = row.parts.indices.flatMap { p ->
        val whole = Piece(row.texts[p], row.parts[p].left, row.parts[p].right)
        NUMBER.findAll(whole.text).map { pieceOf(whole, it.range) }
    }

    private fun digits(p: Piece) = p.text.trim('₹', '-')
    private fun isZero(p: Piece) = digits(p).none { it in '1'..'9' }
    private fun takenOff(p: Piece): Charge? =
        if ('-' in p.text && MONEY.containsMatchIn(digits(p))) minorOf(p)?.let { Charge(BillLineKind.CHARGE, "Discount", -it) } else null
    private fun minorOf(p: Piece): Long? = Extract.amountToMinor(digits(p))?.takeIf { it <= BillLine.MAX_MINOR }

    /** "Discount 50.00", but not "Off White Kurta 1 799.00 799.00": a row with other numbers must name nothing else. */
    private fun discountIn(row: Row, amount: Piece, others: List<Piece>): Charge? {
        if (!DISCOUNT.containsMatchIn(row.text) || ROUNDING.containsMatchIn(row.text)) return null
        if ('₹' !in amount.text && !MONEY.containsMatchIn(digits(amount))) return null
        if (others.isNotEmpty() && letters(row.text.replace(DISCOUNT_WORDS, "")) >= 3) return null
        return minorOf(amount)?.let { Charge(BillLineKind.CHARGE, "Discount", -it) }
    }

    private fun amountOf(numbers: List<Piece>, row: Row, table: Table?): Piece? {
        if (table == null) return numbers.lastOrNull()?.takeIf { MONEY.containsMatchIn(digits(it)) }
        val nearest = if (table.amountIsLast) numbers.lastOrNull() else numbers.minByOrNull { abs(it.centre - table.amount.centre) }
        return nearest?.takeIf { it.right > table.amount.left - row.height && (isZero(it) || minorOf(it) != null) }
    }

    /** The first run of pieces with words in them, without numbers that belong to other columns. */
    private fun nameIn(row: Row, amount: Piece, table: Table?): String {
        val first = row.texts.indices.firstOrNull { letters(row.texts[it]) >= 3 && row.parts[it].left < amount.left } ?: return ""
        val run = generateSequence(first) { it + 1 }.takeWhile { it < row.texts.size && letters(row.texts[it]) >= 3 && row.parts[it].left < amount.left }.toList()
        var name = run.joinToString(" ") { row.texts[it] }
        Regex("""\s\d[\d,]*\.\d{2}\b.*$""").find(name)?.let { name = name.substring(0, it.range.first) }
        // A row number or a count printed before the name, unless the name itself starts with a number.
        val before = table != null && (table.numbered || table.quantityFirst || row.parts[first].left < table.nameLeft - row.height / 2)
        if (before && table?.quantityFirst != true) name = name.replace(Regex("""^(?:\W*\d{1,3}[.)]?\s+){1,2}(?=\S*[A-Za-z\d])"""), "")
        name = name.replace(Regex("""^\d{8,}\s*(?=\D)"""), "")
        return if (table?.taxCodes == true) name.replace(Regex("""\s+\d{4,8}(?:\s+\d.*)?$"""), "") else name
    }

    private val TIMES = Regex("""(?i)^\W*(\d{1,3})\s*(?:x\s|\s)\s*(?=\S*[A-Za-z])""")

    /** The two numbers, usually quantity and rate, that multiply to the amount. */
    private fun factors(others: List<Piece>, minor: Long?): Pair<BigDecimal, BigDecimal>? {
        if (minor == null) return null
        val values = others.mapNotNull { p -> digits(p).replace(",", "").toBigDecimalOrNull() }
        for ((a, first) in values.withIndex()) for (second in values.drop(a + 1)) {
            if (first.multiply(second).movePointRight(2).compareTo(minor.toBigDecimal()) == 0) return first to second
        }
        return null
    }

    /** The quantity in thousandths, and the name without it. Only a count that explains the amount is believed. */
    private fun quantityOf(others: List<Piece>, name: String, minor: Long, table: Table?): Pair<Long, String>? {
        factors(others, minor)?.let { (first, second) ->
            val count = when {
                // Only weights are printed to the gram: "1.250 x 40.00".
                (first.scale() == 3) != (second.scale() == 3) -> if (first.scale() == 3) first else second
                // The price of one has paise more often than the count has.
                first.stripTrailingZeros().scale() > 0 && second.stripTrailingZeros().scale() <= 0 || table?.rateFirst(first, second) == true -> second
                else -> first
            }
            return count.movePointRight(3).toLong().takeIf { it > 0 }?.let { it to name.removeSuffix(" ${count.toPlainString()}").removePrefix("${count.toPlainString()} ") }
        }
        val leading = TIMES.find(name)?.takeIf { table?.quantityFirst == true || it.value.contains('x', ignoreCase = true) } ?: return null
        return leading.groupValues[1].toLong() * 1000 to name.substring(leading.range.last + 1)
    }

    private fun Table.rateFirst(first: BigDecimal, second: BigDecimal) = first > second && second.stripTrailingZeros().scale() <= 0 && first >= 10.toBigDecimal()

    private const val MORE_NAME_ROWS = 3
    private const val MAX_NAME = 80

    fun tidyName(raw: String): String {
        val t = raw.replace(Regex("""\s+"""), " ").trim(' ', '.', ',', '-', '*', ':', '|', '#').take(MAX_NAME)
        val shouting = t.none(Char::isLowerCase)
        return if (!shouting) t else t.lowercase().replace(Regex("""(?<![a-z0-9'])[a-z]""")) { it.value.uppercase() }
    }

    // --- tax and charges ---

    private class Charge(val kind: BillLineKind, val name: String, val minor: Long, val half: Boolean = false)

    private val HALF_TAX = Regex("""(?i)\b[cs]gst""")

    private val DISCOUNT = Regex("""(?i)disc|\bdis\b|\bds\b|\bless\b|coupon|\boff\b""")
    private val DISCOUNT_WORDS = Regex("""(?i)disc\w*|\bdis\b|\bds\b|\bless\b|coupon\w*|\boff\b""")
    private val ROUNDING = Regex("""(?i)\bround""")
    private val TAX = Regex("""(?i)g\W?s\W?t|\bvat|\bc[ea]ss\b|\btax\b|\bs\w?tx?\b""")
    private val EXTRA = listOf(
        "Service charge" to Regex("""(?i)service\s*ch|\bs\W{0,2}\s*c(?:h\w*)?\b|\bs\w{1,2}\s*charge"""),
        "Packing" to Regex("""(?i)packing|packag"""),
        "Delivery" to Regex("""(?i)deliver|freight|shipping"""),
        "Tip" to Regex("""(?i)\btip\b"""),
    )

    private fun chargesIn(row: Row): List<Charge> = ReceiptAmount.figures(row).mapNotNull { f ->
        val label = f.label.ifBlank { row.text } // Too short to be a label elsewhere: "S.C. 10%".
        val extra = EXTRA.firstOrNull { (_, words) -> words.containsMatchIn(label) }?.first
        when {
            !f.money && extra == null || f.minor !in 1..BillLine.MAX_MINOR -> null
            ROUNDING.containsMatchIn(label) -> null // What's left over is the rounding.
            DISCOUNT.containsMatchIn(label) -> Charge(BillLineKind.CHARGE, "Discount", -f.minor)
            extra != null -> Charge(BillLineKind.CHARGE, extra, f.minor)
            TAX.containsMatchIn(label) -> Charge(BillLineKind.TAX, "Tax", f.minor, HALF_TAX.containsMatchIn(label))
            else -> null
        }
    }

    /** Also "Discount -50.00": an amount paid never has a minus, so [ReceiptAmount] skips those. */
    private fun chargesBelow(row: Row): List<Charge> {
        val found = chargesIn(row)
        if (!DISCOUNT.containsMatchIn(row.text) || ROUNDING.containsMatchIn(row.text)) return found
        return found + numbersIn(row).mapNotNull(::takenOff).filter { off -> found.none { it.minor == off.minor } }
    }

    /** CGST and SGST are always equal, so when only one of the two could be read the other is known. */
    private fun withTwins(charges: List<Charge>): List<Charge> =
        charges + charges.filter { it.half && charges.count { c -> c.minor == it.minor } == 1 }

    /**
     * The fewest charges that bring [items] to [total]. Bills print the same tax several times (per rate, in total, in a
     * summary), or only mention tax that the prices already include, so what's printed can't simply be added up.
     */
    private fun settle(items: Long, printed: List<Charge>, total: Long): List<BillLine>? {
        val charges = printed.take(MAX_CHARGES)
        var best = -1
        var bestLeft = 0L
        for (set in 0 until (1 shl charges.size)) {
            val left = total - items - charges.indices.sumOf { if (set shr it and 1 == 1) charges[it].minor else 0L }
            if (abs(left) >= MAX_ROUNDING) continue
            val fewer = Integer.bitCount(set) - Integer.bitCount(best)
            // Among as many charges, the ones that leave the least to rounding.
            if (best < 0 || fewer < 0 || fewer == 0 && abs(left) < bestLeft) {
                best = set
                bestLeft = abs(left)
            }
        }
        if (best < 0) return null
        val used = charges.filterIndexed { i, _ -> best shr i and 1 == 1 }
        val rounding = total - items - used.sumOf { it.minor }
        return asLines(used) + if (rounding == 0L) emptyList() else listOf(BillLine("Rounding", Money(rounding), BillLineKind.CHARGE))
    }

    /** One line per kind of charge: CGST, SGST and the rest are all "Tax". */
    private fun asLines(charges: List<Charge>): List<BillLine> = charges.sortedBy { it.kind }.groupBy { it.name }
        .map { (name, same) -> BillLine(name, Money(same.sumOf { it.minor }), same.first().kind) }

    private const val MAX_CHARGES = 12
    private const val MAX_ROUNDING = 100L
}
