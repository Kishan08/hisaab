package app.hisaab.domain.receipt

import kotlin.math.abs

/** Puts recognised pieces of text back into the printed rows they came from. */
internal object ReceiptRows {

    class Row(val parts: List<OcrLine>) {
        /** The text of each piece, with every "₹" put back where the recogniser lost it. */
        val texts = parts.map { restored(it, it.rupees) }
        val text = texts.joinToString(" ")
        val height = parts.maxOf { it.height }
        val centre = parts.sumOf { (it.top + it.bottom) / 2 } / parts.size
    }

    /** Labels and their values are often far apart, so they arrive as separate pieces: join what sits side by side. */
    fun of(lines: List<OcrLine>): List<Row> {
        val rows = mutableListOf<MutableList<OcrLine>>()
        for (line in lines.filter { it.text.isNotBlank() }.sortedBy { it.top + it.bottom }) {
            val centre = (line.top + line.bottom) / 2
            val row = rows.lastOrNull()?.takeIf { row ->
                val rowCentre = row.sumOf { (it.top + it.bottom) / 2 } / row.size
                val smaller = minOf(line.height, row.minOf { it.height })
                val overlap = smaller * 3 / 4 // The boxes have a margin, so neighbours can overlap.
                abs(centre - rowCentre) * 2 < smaller && row.none { it.left < line.right - overlap && line.left < it.right - overlap }
            }
            if (row != null) row += line else rows += mutableListOf(line)
        }
        return rows.map { row -> Row(row.sortedBy { it.left }) }
    }

    private val RUPEE_WORD = Regex("""(?i)(?<![a-z])(?:(?:rs|ro|inr)\s*[.:]?\s*(?=\d)|r\.(?=\d[\d,]*\.\d\d(?!\d)))""")
    private val COMMA_DECIMALS = Regex("""(?<=\d),(?=\d\d(?![\d.,]))""")
    private val SPLIT_DECIMALS = Regex("""(?<=\d)(?:\. | \.)(?=\d\d(?!\d))""")

    /** "1, 250.00" and "₹1, 250". Without paise or "₹" it may be a list or a date: "Nov 5, 2026". */
    private val SPLIT_THOUSANDS = Regex("""(?<=\d)(?:, | ,)(?=(?:\d\d ?, ?)*\d{3}\.\d\d(?!\d))|(?<=₹\d{1,3})(?:, | ,)(?=\d{3}(?!\d))""")

    private fun tidy(text: String) = text.replace(RUPEE_WORD, "₹").replace(SPLIT_DECIMALS, ".").replace(SPLIT_THOUSANDS, ",").replace(COMMA_DECIMALS, ".").replace("/-", " ")

    /** The tidied text with the given "₹" [marks] put back. */
    fun restored(line: OcrLine, marks: List<RupeeMark>): String {
        val out = StringBuilder(line.text)
        for (m in marks.sortedByDescending { it.index }) {
            if (m.index !in line.text.indices) continue
            if (m.sign == RupeeSign.BEFORE) out.insert(m.index, "₹") else out.setCharAt(m.index, '₹')
        }
        return tidy(out.toString())
    }
}
