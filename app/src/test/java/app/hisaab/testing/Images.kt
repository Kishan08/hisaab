package app.hisaab.testing

import app.hisaab.receipt.ocr.RgbImage
import java.io.InputStream

/** Decodes with the PC's own ImageIO. By reflection, because Android's class path hides it at compile time. */
fun readImage(input: InputStream): RgbImage {
    val image = Class.forName("javax.imageio.ImageIO").getMethod("read", InputStream::class.java).invoke(null, input)!!
    val type = Class.forName("java.awt.image.BufferedImage")
    val int = Int::class.javaPrimitiveType
    val w = type.getMethod("getWidth").invoke(image) as Int
    val h = type.getMethod("getHeight").invoke(image) as Int
    val pixels = type.getMethod("getRGB", int, int, int, int, IntArray::class.java, int, int).invoke(image, 0, 0, w, h, null, 0, w) as IntArray
    return RgbImage(w, h, pixels)
}

/** Shrinks to at most [maxPixels], as the app does with large photos. */
fun RgbImage.fitting(maxPixels: Int): RgbImage {
    if (width.toLong() * height <= maxPixels) return this
    val scale = kotlin.math.sqrt(maxPixels.toFloat() / (width.toFloat() * height))
    val w = (width * scale).toInt()
    val h = (height * scale).toInt()
    val out = IntArray(w * h)
    for (y in 0 until h) for (x in 0 until w) {
        val fx = ((x + 0.5f) / scale - 0.5f).coerceIn(0f, width - 1.001f)
        val fy = ((y + 0.5f) / scale - 0.5f).coerceIn(0f, height - 1.001f)
        val i = fy.toInt() * width + fx.toInt()
        val dx = fx - fx.toInt()
        val dy = fy - fy.toInt()
        fun channel(shift: Int): Int {
            fun at(p: Int) = (pixels[p] shr shift and 255).toFloat()
            val top = at(i) * (1 - dx) + at(i + 1) * dx
            val bottom = at(i + width) * (1 - dx) + at(i + width + 1) * dx
            return (top * (1 - dy) + bottom * dy + 0.5f).toInt() shl shift
        }
        out[y * w + x] = channel(16) or channel(8) or channel(0)
    }
    return RgbImage(w, h, out)
}
