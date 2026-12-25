package app.hisaab.receipt.ocr

import app.hisaab.core.model.BillLineKind
import app.hisaab.domain.receipt.ReceiptDraft
import app.hisaab.domain.receipt.ReceiptParser
import app.hisaab.parser.Extract
import app.hisaab.testing.fitting
import app.hisaab.testing.readImage
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors

/**
 * Scans the real bills in `bill-samples/` and compares them with `bill-samples/expected.tsv`. The bills are private,
 * so the folder isn't in the repository and the test is skipped without it. The columns are explained in the file.
 */
class BillSamplesTest {

    private class Bill(val file: String, val amount: String, val date: String, val time: String, val name: String, val method: String, val misses: Set<String>, val items: String)

    @Test fun `bills are read as well as before`() {
        val list = File(folder, "expected.tsv")
        assumeTrue("No bill-samples folder", list.exists())
        val bills = list.readLines().filter { it.isNotBlank() && !it.startsWith("#") }.map { line ->
            val c = line.split('\t')
            require(c.size == 8) { "Expected 8 columns: $line" }
            Bill(c[0], c[1], c[2], c[3], c[4], c[5], c[6].split(' ').filter(String::isNotEmpty).toSet(), c[7])
        }
        val queue = ConcurrentLinkedQueue(bills)
        val pool = Executors.newFixedThreadPool(ENGINES)
        val problems = try {
            List(ENGINES) { pool.submit(Callable { newEngine().use { e -> generateSequence { queue.poll() }.flatMap { check(it, scan(e, it)) }.toList() } }) }
                .flatMap { it.get() }
        } finally {
            pool.shutdown()
        }
        assertEquals("Read worse than before:\n" + problems.sorted().joinToString("\n"), 0, problems.size)
    }

    private fun scan(engine: OcrEngine, bill: Bill): ReceiptDraft {
        val image = File(folder, bill.file).inputStream().use(::readImage).fitting(MAX_PIXELS)
        // As if scanned soon after paying: dates in the future or long ago are ignored.
        val today = if (bill.date.isEmpty()) LocalDate.now() else LocalDate.parse(bill.date).plusDays(2)
        return ReceiptParser.parse(engine.read(image), today)
    }

    private fun check(bill: Bill, d: ReceiptDraft): List<String> {
        val problems = mutableListOf<String>()
        fun compare(field: String, expected: String, actual: String?) {
            if (expected.isNotEmpty() && field !in bill.misses && expected != actual) problems += "${bill.file}: $field is $actual, expected $expected"
        }
        val minor = Extract.amountToMinor(bill.amount)
        if ("choose" in bill.misses) {
            val fine = d.amount?.minor == minor || d.amount == null && d.amountOptions.any { it.minor == minor }
            if (!fine) problems += "${bill.file}: amount is ${d.amount?.minor}, options ${d.amountOptions.map { it.minor }}, expected $minor"
        } else {
            compare("amount", minor.toString(), d.amount?.minor?.toString())
        }
        compare("date", bill.date, d.date?.toString())
        compare("time", bill.time, d.time?.toString())
        compare("name", bill.name, d.merchant)
        compare("method", bill.method, d.paymentMethod?.name ?: "CARD".takeIf { d.someCard })
        // Items are counted only when everything on the bill adds up to the amount.
        val explained = d.lines.isNotEmpty() && d.lines.sumOf { it.amount.minor } == d.amount?.minor
        compare("items", bill.items, d.lines.count { it.kind == BillLineKind.ITEM }.toString().takeIf { explained })
        return problems
    }

    private fun newEngine(): OcrEngine {
        val assets = File("src/main/assets/ocr")
        return OcrEngine(File(assets, "det.onnx").readBytes(), File(assets, "rec.onnx").readBytes(), characterList(File(assets, "characters.txt").readBytes()))
    }

    private companion object {
        val folder = File("../bill-samples")

        /** Each engine uses up to 4 threads. */
        val ENGINES = (Runtime.getRuntime().availableProcessors() / 5).coerceIn(1, 3)

        /** The same limit the app puts on photos. */
        const val MAX_PIXELS = 6_000_000
    }
}
