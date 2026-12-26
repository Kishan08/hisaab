package app.hisaab.receipt.ocr

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import app.hisaab.domain.receipt.OcrLine
import app.hisaab.domain.receipt.RupeeMark
import app.hisaab.domain.receipt.RupeeSign
import java.nio.FloatBuffer
import kotlin.math.roundToInt

/** The recogniser's characters, one per line. Works with any line ending, in case Git changed them. */
fun characterList(file: ByteArray): List<String> = file.inputStream().reader().readLines()

/**
 * Reads text on the device with the bundled PP-OCRv5 models: one finds lines of text, the other reads each line.
 * Not thread-safe. Holds tens of megabytes, so close it after use.
 */
class OcrEngine(detector: ByteArray, recogniser: ByteArray, characters: List<String>) : AutoCloseable {

    private val env = OrtEnvironment.getEnvironment()
    private val options = OrtSession.SessionOptions().apply {
        setIntraOpNumThreads(Runtime.getRuntime().availableProcessors().coerceIn(1, 4))
    }
    private val detect = env.createSession(detector, options)
    private val recognise = env.createSession(recogniser, options)

    /** Class 0 is "no character"; the space comes after the listed characters. */
    private val decoder = LineDecoder(listOf("") + characters + " ")

    /**
     * [checkActive] is called between lines and may throw to stop early. [onProgress] gets the lines of text found, placed
     * on [image] as it was given, and how many of them have been read.
     */
    fun read(image: RgbImage, checkActive: () -> Unit = {}, onProgress: (List<TextBox>, Int) -> Unit = { _, _ -> }): List<OcrLine> {
        val found = findText(image)
        // Lines of a photo taken sideways stand on end.
        val onEnd = found.count { it.height > it.width * 1.5f }
        if (onEnd >= MIN_LINES && onEnd > found.count { it.width > it.height * 1.5f }) {
            val turned = image.turned()
            val foundTurned = findText(turned)
            val shown = foundTurned.map { it.turnedBack(image.height) }
            return read(turned, foundTurned, checkActive) { onProgress(shown, it) }
        }
        return read(image, found, checkActive) { onProgress(found, it) }
    }

    private fun read(image: RgbImage, found: List<TextBox>, checkActive: () -> Unit, onRead: (Int) -> Unit): List<OcrLine> {
        onRead(0)
        val boxes = if (isUpsideDown(image, found)) found.map { it.flipped(image.width, image.height) } else found
        val upright = if (boxes === found) image else image.flipped()
        val page = PageTilt.of(boxes)
        return boxes.mapIndexedNotNull { i, box ->
            checkActive()
            val (text, rupees) = recognise(upright, box, decoder::decode)
            onRead(i + 1)
            if (text.isBlank()) null else line(box, text, rupees, page)
        }
    }

    /** Reads a few long lines both ways; the recogniser is far surer of text that is the right way up. */
    private fun isUpsideDown(image: RgbImage, boxes: List<TextBox>): Boolean {
        val sample = boxes.sortedByDescending { it.width / it.height }.take(SAMPLE_LINES)
        if (boxes.size < MIN_LINES) return false
        fun sureness(turn: (TextBox) -> TextBox) = sample.map { recognise(image, turn(it), decoder::sureness) }.average()
        val asIs = sureness { it }
        return asIs < CLEAR && sureness { it.copy(cos = -it.cos, sin = -it.sin) } > asIs + 0.1
    }

    private fun findText(image: RgbImage): List<TextBox> {
        val scale = minOf(1f, DETECT_SIDE.toFloat() / maxOf(image.width, image.height))
        fun side(v: Int) = ((v * scale / 32).roundToInt() * 32).coerceAtLeast(32)
        val w = side(image.width)
        val h = side(image.height)
        val input = image.tensor(TextBox.upright(image.width, image.height), w, h, DETECT_MEAN, DETECT_STD)
        val map = run(detect, input, w, h) { _, data -> data }
        val sx = image.width.toFloat() / w
        val sy = image.height.toFloat() / h
        // The two scales differ by a rounding to 32 pixels at most, so the angle is kept.
        return TextBoxes.find(map, w, h).map {
            it.copy(centreX = it.centreX * sx, centreY = it.centreY * sy, width = it.width * sx, height = it.height * sy)
        }
    }

    private fun <T> recognise(image: RgbImage, box: TextBox, use: (FloatArray, Int, Int) -> T): T {
        val w = (LINE_HEIGHT * box.width / box.height).roundToInt().coerceIn(LINE_HEIGHT, MAX_LINE_WIDTH)
        val input = image.tensor(box, w, LINE_HEIGHT, HALF, HALF)
        return run(recognise, input, w, LINE_HEIGHT) { shape, data -> use(data, shape[1].toInt(), shape[2].toInt()) }
    }

    private fun <T> run(session: OrtSession, input: FloatArray, width: Int, height: Int, use: (LongArray, FloatArray) -> T): T =
        OnnxTensor.createTensor(env, FloatBuffer.wrap(input), longArrayOf(1, 3, height.toLong(), width.toLong())).use { tensor ->
            session.run(mapOf(session.inputNames.first() to tensor)).use { result ->
                val out = result[0] as OnnxTensor
                val buffer = out.floatBuffer
                use(out.info.shape, FloatArray(buffer.remaining()).also(buffer::get))
            }
        }

    /** Positions are turned back by the page's tilt, so the two ends of a printed row get the same height. */
    private fun line(box: TextBox, text: String, rupees: List<RupeeMark>, page: PageTilt): OcrLine {
        val (x, y) = page.straighten(box)
        return OcrLine(
            text = text,
            left = (x - box.width / 2).roundToInt(),
            top = (y - box.height / 2).roundToInt(),
            right = (x + box.width / 2).roundToInt(),
            bottom = (y + box.height / 2).roundToInt(),
            rupees = rupees,
        )
    }

    override fun close() {
        detect.close()
        recognise.close()
        options.close()
    }

    private companion object {
        const val DETECT_SIDE = 1280
        const val LINE_HEIGHT = 48
        const val MAX_LINE_WIDTH = 2400
        const val MIN_LINES = 5
        const val SAMPLE_LINES = 5
        const val CLEAR = 0.9
        val DETECT_MEAN = floatArrayOf(0.485f, 0.456f, 0.406f)
        val DETECT_STD = floatArrayOf(0.229f, 0.224f, 0.225f)
        val HALF = floatArrayOf(0.5f, 0.5f, 0.5f)
    }
}

/** Turns the recogniser's per-step scores into text, and finds the "₹" it never writes but does give a tiny score. */
internal class LineDecoder(private val characters: List<String>) {
    private val rupee = characters.indexOf("₹")

    private class Char(val text: String, val step: Int)

    fun decode(scores: FloatArray, steps: Int, classes: Int): Pair<String, List<RupeeMark>> {
        require(classes == characters.size) { "The character list doesn't match the model" }
        val chars = mutableListOf<Char>()
        var previous = 0
        for (t in 0 until steps) {
            var best = 0
            for (c in 1 until classes) if (scores[t * classes + c] > scores[t * classes + best]) best = c
            if (best != 0 && best != previous) chars += Char(characters[best], t)
            previous = best
        }
        val marks = mutableListOf<RupeeMark>()
        val text = StringBuilder()
        chars.forEachIndexed { i, c ->
            rupeeAt(chars, i) { t -> scores[t * classes + rupee] }?.let { marks += RupeeMark(text.length, it) }
            text.append(c.text)
        }
        // Smudges and handwriting give many false marks; a printed line has one amount, or a few.
        if (marks.size > MAX_MARKS) marks.clear()
        val lead = text.length - text.trimStart().length
        return text.toString().trim() to marks.map { it.copy(index = it.index - lead) }.filter { it.index >= 0 }
    }

    /** How sure the recogniser is of the characters it read, from 0 to 1. */
    fun sureness(scores: FloatArray, steps: Int, classes: Int): Double {
        val best = (0 until steps).mapNotNull { t ->
            val c = (0 until classes).maxBy { scores[t * classes + it] }
            if (c == 0) null else scores[t * classes + c]
        }
        return if (best.isEmpty()) 0.0 else best.average()
    }

    /**
     * On rendered amounts in 8 fonts, a "₹" scored above 1e-5 every time and plain digits never above 1e-6. The score
     * peaks on the character that replaced it, or a few steps earlier when it was left out.
     */
    private fun rupeeAt(chars: List<Char>, i: Int, score: (Int) -> Float): RupeeSign? {
        if (chars[i].text == " ") return null
        val before = chars.getOrNull(i - 1)
        // Only the start of a number can have a currency sign.
        if (before != null && (before.text[0].isDigit() || before.text in listOf(".", ","))) return null
        val next = chars.drop(i + 1).firstOrNull { it.text != " " }
        val step = chars[i].step
        val here = score(step)
        val earliest = maxOf((before?.takeIf { it.text != " " }?.step ?: -1) + 1, step - LOOK_BACK, 0)
        val earlier = (earliest..step - 2).maxOfOrNull(score) ?: 0f
        return when {
            here >= FOUND && here >= earlier && (before == null || before.text in listOf(" ", ":")) && next?.text?.get(0)?.isDigit() == true ->
                if (here >= SURE) RupeeSign.REPLACED else RupeeSign.MAYBE_REPLACED
            earlier >= FOUND && chars[i].text[0].isDigit() -> RupeeSign.BEFORE
            else -> null
        }
    }

    private companion object {
        const val FOUND = 1e-5f
        const val SURE = 5e-5f
        const val LOOK_BACK = 8
        const val MAX_MARKS = 3
    }
}
