package app.hisaab.receipt.ocr

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

/**
 * How the printed rows slope. In a photo taken at an angle the slope changes down the page, so it's [tilt] plus a
 * remainder of [offset] + [perRow] * y.
 */
internal class PageTilt private constructor(private val tilt: Float, private val centre: Float, private val offset: Float, private val perRow: Float) {

    /** The box's centre with the slope taken out, so the two ends of a printed row get the same height. */
    fun straighten(box: TextBox): Pair<Float, Float> {
        val (x, y) = turn(box, tilt)
        val rest = (offset + perRow * y).coerceIn(-MAX_REST, MAX_REST)
        return x to y - (x - centre) * tan(rest)
    }

    companion object {
        private const val MAX_REST = 0.09f
        private const val ENOUGH_LINES = 6

        private fun turn(box: TextBox, tilt: Float): Pair<Float, Float> =
            box.centreX * cos(tilt) + box.centreY * sin(tilt) to -box.centreX * sin(tilt) + box.centreY * cos(tilt)

        fun of(boxes: List<TextBox>): PageTilt {
            if (boxes.isEmpty()) return PageTilt(0f, 0f, 0f, 0f)
            // The angle of a short word is mostly noise.
            val long = boxes.filter { it.width > it.height * 3 }.ifEmpty { boxes }
            val tilt = long.map { atan2(it.sin, it.cos) }.sorted().let { it[it.size / 2] }
            val centre = boxes.map { turn(it, tilt).first }.average().toFloat()
            val rest = long.map { Triple(turn(it, tilt).second, atan2(it.sin, it.cos) - tilt, it.width) }.filter { abs(it.second) < MAX_REST }
            if (rest.size < ENOUGH_LINES) return PageTilt(tilt, centre, 0f, 0f)
            // Least squares, long lines counting more.
            val weight = rest.sumOf { it.third.toDouble() }
            val meanY = rest.sumOf { (y, _, w) -> y.toDouble() * w } / weight
            val meanAngle = rest.sumOf { (_, a, w) -> a.toDouble() * w } / weight
            val spread = rest.sumOf { (y, _, w) -> (y - meanY) * (y - meanY) * w }
            val slope = if (spread == 0.0) 0.0 else rest.sumOf { (y, a, w) -> (y - meanY) * (a - meanAngle) * w } / spread
            return PageTilt(tilt, centre, (meanAngle - slope * meanY).toFloat(), slope.toFloat())
        }
    }
}
