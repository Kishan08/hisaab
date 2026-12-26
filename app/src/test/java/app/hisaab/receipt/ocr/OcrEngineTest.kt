package app.hisaab.receipt.ocr

import app.hisaab.core.model.Money
import app.hisaab.core.model.PaymentMethod
import app.hisaab.domain.receipt.ReceiptParser
import app.hisaab.domain.receipt.RupeeMark
import app.hisaab.domain.receipt.RupeeSign
import app.hisaab.testing.readImage
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.LocalTime

/** Runs the bundled models on rendered receipts (made for this test, not real ones). */
class OcrEngineTest {

    private fun scan(name: String) = javaClass.getResourceAsStream("/receipts/$name")!!.use(::readImage)
        .let { ReceiptParser.parse(engine.read(it), LocalDate.of(2026, 12, 25)) }

    @Test fun `payment app screens`() {
        for ((file, minor) in listOf("upi-light.jpg" to 50_000L, "upi-green.jpg" to 235_000L)) {
            val d = scan(file)
            assertEquals(file, Money(minor), d.amount)
            assertEquals(LocalDate.of(2026, 12, 24), d.date)
            assertEquals(LocalTime.of(19, 42), d.time)
            assertEquals("Sharma Kirana Store", d.merchant)
            assertEquals(PaymentMethod.UPI, d.paymentMethod)
            assertEquals("635812904417", d.upiRef)
        }
    }

    @Test fun `tilted, blurred and unevenly lit bill`() {
        val d = scan("bill-photo.jpg")
        assertEquals(Money(28_350), d.amount)
        assertEquals(LocalDate.of(2026, 12, 24), d.date)
        assertEquals("Annapurna Restaurant", d.merchant)
    }

    @Test fun `photo taken sideways or upside down`() {
        val bill = javaClass.getResourceAsStream("/receipts/bill-photo.jpg")!!.use(::readImage)
        for ((name, image) in listOf("right" to bill.turned(), "left" to bill.turned().flipped(), "upside down" to bill.flipped())) {
            val d = ReceiptParser.parse(engine.read(image), LocalDate.of(2026, 12, 25))
            assertEquals(name, Money(28_350), d.amount)
            assertEquals(name, "Annapurna Restaurant", d.merchant)
        }
    }

    @Test fun `progress places the lines on the photo as it was taken`() {
        val bill = javaClass.getResourceAsStream("/receipts/bill-photo.jpg")!!.use(::readImage)
        fun progress(image: RgbImage) = mutableListOf<Pair<List<TextBox>, Int>>().also { all -> engine.read(image, onProgress = { boxes, read -> all += boxes to read }) }
        fun TextBox.isOn(others: List<TextBox>) = others.any { kotlin.math.hypot(it.centreX - centreX, it.centreY - centreY) < 12 }

        val upright = progress(bill)
        val lines = upright.first().first
        assertEquals((0..lines.size).toList(), upright.map { it.second })

        // Turning the photo a quarter clockwise moves (x, y) to (height - y, x).
        val sideways = progress(bill.turned()).first().first
        val expected = lines.map { it.copy(centreX = bill.height - it.centreY, centreY = it.centreX) }
        assertTrue(sideways.count { it.isOn(expected) } > sideways.size * 0.8)
        assertTrue("they stand on end", sideways.filter { it.width > it.height * 3 }.all { kotlin.math.abs(it.sin) > 0.9f })

        val flipped = progress(bill.flipped()).first().first
        assertTrue(flipped.count { it.isOn(lines.map { l -> l.flipped(bill.width, bill.height) }) } > flipped.size * 0.8)
    }

    @Test fun `blank image has no text`() {
        assertTrue(engine.read(RgbImage(300, 200, IntArray(60_000) { 0xFFFFFF })).isEmpty())
    }

    @Test fun `decoder places the lost rupee sign`() {
        val chars = listOf("", "2", "5", "0", "₹", " ")
        fun decode(steps: List<Int>, rupeeStep: Int, score: Float): Pair<String, List<RupeeMark>> {
            val scores = FloatArray(steps.size * chars.size)
            steps.forEachIndexed { t, c -> scores[t * chars.size + c] = 0.9f }
            scores[rupeeStep * chars.size + 4] = score
            return LineDecoder(chars).decode(scores, steps.size, chars.size)
        }
        assertEquals("250" to listOf(RupeeMark(0, RupeeSign.REPLACED)), decode(listOf(0, 1, 0, 2, 0, 3), 1, 1e-3f))
        assertEquals("250" to listOf(RupeeMark(0, RupeeSign.MAYBE_REPLACED)), decode(listOf(0, 1, 0, 2, 0, 3), 1, 2e-5f))
        assertEquals("50" to listOf(RupeeMark(0, RupeeSign.BEFORE)), decode(listOf(0, 0, 0, 0, 2, 0, 3), 1, 1e-3f))
        assertEquals("250" to emptyList<RupeeMark>(), decode(listOf(0, 1, 0, 2, 0, 3), 1, 1e-7f))
    }

    companion object {
        private val assets = File("src/main/assets/ocr")
        private val engine by lazy {
            OcrEngine(File(assets, "det.onnx").readBytes(), File(assets, "rec.onnx").readBytes(), characterList(File(assets, "characters.txt").readBytes()))
        }

        @AfterClass @JvmStatic fun close() = engine.close()
    }

    @Test fun `the character list survives Windows line endings`() {
        assertEquals(listOf("0", "1", " "), characterList("0\r\n1\r\n \r\n".toByteArray()))
        assertEquals(listOf("0", "1", " "), characterList("0\n1\n \n".toByteArray()))
    }
}
