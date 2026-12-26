package app.hisaab.receipt.ocr

import kotlin.math.ceil
import kotlin.math.hypot

/** Packed 0xRRGGBB pixels. Plain Kotlin rather than Bitmap, so recognition can be unit-tested on the JVM. */
class RgbImage(val width: Int, val height: Int, val pixels: IntArray) {
    init {
        require(width > 0 && height > 0 && pixels.size == width * height)
    }

    /** Turned a quarter clockwise. */
    fun turned() = RgbImage(height, width, IntArray(pixels.size) { i -> pixels[(height - 1 - i % height) * width + i / height] })

    /** Turned upside down. */
    fun flipped() = RgbImage(width, height, pixels.reversedArray())

    /**
     * Resamples [box] to [outWidth] x [outHeight] as a normalised channel-first tensor in BGR order, which is what
     * the models were trained on. Averages several samples per pixel when shrinking, so thin strokes survive.
     */
    internal fun tensor(box: TextBox, outWidth: Int, outHeight: Int, mean: FloatArray, std: FloatArray): FloatArray {
        val out = FloatArray(3 * outWidth * outHeight)
        val plane = outWidth * outHeight
        val stepX = box.width / outWidth
        val stepY = box.height / outHeight
        val nx = ceil(stepX - 0.25f).toInt().coerceIn(1, MAX_SAMPLES)
        val ny = ceil(stepY - 0.25f).toInt().coerceIn(1, MAX_SAMPLES)
        val scale = 1f / (nx * ny * 255f)
        for (y in 0 until outHeight) for (x in 0 until outWidth) {
            var r = 0f
            var g = 0f
            var b = 0f
            for (sy in 0 until ny) for (sx in 0 until nx) {
                val along = (x + (sx + 0.5f) / nx) * stepX - box.width / 2
                val down = (y + (sy + 0.5f) / ny) * stepY - box.height / 2
                val px = (box.centreX + along * box.cos - down * box.sin - 0.5f).coerceIn(0f, width - 1f)
                val py = (box.centreY + along * box.sin + down * box.cos - 0.5f).coerceIn(0f, height - 1f)
                val x0 = px.toInt()
                val y0 = py.toInt()
                val x1 = minOf(x0 + 1, width - 1)
                val y1 = minOf(y0 + 1, height - 1)
                val fx = px - x0
                val fy = py - y0
                val p00 = pixels[y0 * width + x0]
                val p10 = pixels[y0 * width + x1]
                val p01 = pixels[y1 * width + x0]
                val p11 = pixels[y1 * width + x1]
                val w00 = (1 - fx) * (1 - fy)
                val w10 = fx * (1 - fy)
                val w01 = (1 - fx) * fy
                val w11 = fx * fy
                r += (p00 shr 16 and 255) * w00 + (p10 shr 16 and 255) * w10 + (p01 shr 16 and 255) * w01 + (p11 shr 16 and 255) * w11
                g += (p00 shr 8 and 255) * w00 + (p10 shr 8 and 255) * w10 + (p01 shr 8 and 255) * w01 + (p11 shr 8 and 255) * w11
                b += (p00 and 255) * w00 + (p10 and 255) * w10 + (p01 and 255) * w01 + (p11 and 255) * w11
            }
            val i = y * outWidth + x
            out[i] = (b * scale - mean[0]) / std[0]
            out[plane + i] = (g * scale - mean[1]) / std[1]
            out[2 * plane + i] = (r * scale - mean[2]) / std[2]
        }
        return out
    }

    private companion object {
        const val MAX_SAMPLES = 4
    }
}

/** A rectangle around a line of text, turned by the angle whose [cos] and [sin] are given. Always reads left to right. */
data class TextBox(val centreX: Float, val centreY: Float, val width: Float, val height: Float, val cos: Float, val sin: Float) {
    /** Where the box is once a page of this size is turned upside down. */
    fun flipped(width: Int, height: Int) = copy(centreX = width - centreX, centreY = height - centreY)

    /** Where a box found on [RgbImage.turned] is on the original image, whose height is given. */
    fun turnedBack(height: Int) = copy(centreX = centreY, centreY = height - centreX, cos = sin, sin = -cos)

    fun scaled(by: Float) = copy(centreX = centreX * by, centreY = centreY * by, width = width * by, height = height * by)

    companion object {
        fun upright(width: Int, height: Int) = TextBox(width / 2f, height / 2f, width.toFloat(), height.toFloat(), 1f, 0f)
    }
}

/** Finds text boxes in the detector's probability map (the "DB" method: threshold, connected areas, grow). */
internal object TextBoxes {
    private const val PIXEL_THRESHOLD = 0.3f
    private const val BOX_THRESHOLD = 0.6f
    private const val GROW = 1.5f
    private const val MIN_SIDE = 3f
    const val MAX_BOXES = 400

    /** Boxes in map coordinates. */
    fun find(map: FloatArray, width: Int, height: Int): List<TextBox> {
        val seen = BooleanArray(map.size)
        val stack = IntArray(map.size)
        val boxes = mutableListOf<TextBox>()
        for (start in map.indices) {
            if (seen[start] || map[start] <= PIXEL_THRESHOLD) continue
            var size = 0
            stack[size++] = start
            seen[start] = true
            var sum = 0f
            var count = 0
            // Only each row's first and last pixel can be on the outline.
            val rows = HashMap<Int, IntArray>()
            while (size > 0) {
                val p = stack[--size]
                val x = p % width
                val y = p / width
                sum += map[p]
                count++
                val ends = rows.getOrPut(y) { intArrayOf(x, x) }
                if (x < ends[0]) ends[0] = x
                if (x > ends[1]) ends[1] = x
                for (ny in maxOf(0, y - 1)..minOf(height - 1, y + 1)) for (nx in maxOf(0, x - 1)..minOf(width - 1, x + 1)) {
                    val n = ny * width + nx
                    if (!seen[n] && map[n] > PIXEL_THRESHOLD) {
                        seen[n] = true
                        stack[size++] = n
                    }
                }
            }
            if (sum / count < BOX_THRESHOLD) continue
            val corners = rows.flatMap { (y, e) ->
                listOf(e[0] to y, e[1] + 1 to y, e[0] to y + 1, e[1] + 1 to y + 1)
            }
            smallestBox(corners)?.let { boxes += it }
            if (boxes.size == MAX_BOXES) break
        }
        return boxes
    }

    /** The smallest rectangle around the points, grown because the detector marks only the core of the letters. */
    private fun smallestBox(points: List<Pair<Int, Int>>): TextBox? {
        val hull = convexHull(points)
        if (hull.size < 3) return null
        var best: TextBox? = null
        var bestArea = Float.MAX_VALUE
        for (i in hull.indices) {
            val (ax, ay) = hull[i]
            val (bx, by) = hull[(i + 1) % hull.size]
            var dx = (bx - ax).toFloat()
            var dy = (by - ay).toFloat()
            val length = hypot(dx, dy)
            dx /= length
            dy /= length
            // One side of the rectangle lies on a hull edge. Name the flatter side the reading direction.
            if (kotlin.math.abs(dx) < kotlin.math.abs(dy)) {
                val t = dx
                dx = dy
                dy = -t
            }
            if (dx < 0) {
                dx = -dx
                dy = -dy
            }
            var minA = Float.MAX_VALUE
            var maxA = -Float.MAX_VALUE
            var minD = Float.MAX_VALUE
            var maxD = -Float.MAX_VALUE
            for ((x, y) in hull) {
                val along = x * dx + y * dy
                val down = -x * dy + y * dx
                minA = minOf(minA, along)
                maxA = maxOf(maxA, along)
                minD = minOf(minD, down)
                maxD = maxOf(maxD, down)
            }
            val w = maxA - minA
            val h = maxD - minD
            if (w * h < bestArea) {
                bestArea = w * h
                val a = (minA + maxA) / 2
                val d = (minD + maxD) / 2
                best = TextBox(a * dx - d * dy, a * dy + d * dx, w, h, dx, dy)
            }
        }
        val b = best ?: return null
        if (minOf(b.width, b.height) < MIN_SIDE) return null
        val grow = b.width * b.height * GROW / (b.width + b.height)
        return b.copy(width = b.width + grow, height = b.height + grow)
    }

    private fun convexHull(points: List<Pair<Int, Int>>): List<Pair<Int, Int>> {
        val sorted = points.distinct().sortedWith(compareBy({ it.first }, { it.second }))
        if (sorted.size < 3) return sorted
        fun cross(o: Pair<Int, Int>, a: Pair<Int, Int>, b: Pair<Int, Int>) =
            (a.first - o.first) * (b.second - o.second) - (a.second - o.second) * (b.first - o.first)
        fun half(pts: List<Pair<Int, Int>>): List<Pair<Int, Int>> {
            val out = ArrayList<Pair<Int, Int>>()
            for (p in pts) {
                while (out.size >= 2 && cross(out[out.size - 2], out[out.size - 1], p) <= 0) out.removeAt(out.size - 1)
                out += p
            }
            return out.dropLast(1)
        }
        return half(sorted) + half(sorted.reversed())
    }
}
