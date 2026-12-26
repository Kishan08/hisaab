package app.hisaab.receipt

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import androidx.core.content.FileProvider
import app.hisaab.di.logFailure
import app.hisaab.domain.receipt.ReceiptDraft
import app.hisaab.domain.receipt.ReceiptParser
import app.hisaab.receipt.ocr.OcrEngine
import app.hisaab.receipt.ocr.characterList
import app.hisaab.receipt.ocr.RgbImage
import app.hisaab.receipt.ocr.TextBox
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.time.Clock
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.sqrt

/** [preview] is a small copy to check the details against. It lives in memory only. */
class ScannedReceipt(val draft: ReceiptDraft, val preview: Bitmap?)

/** How far a scan has got. [lines] are the lines of text found, placed on [preview]; the first [read] of them have been read. */
class ReceiptProgress(val preview: Bitmap, val lines: List<TextBox> = emptyList(), val read: Int = 0)

fun interface ReceiptReader {
    /** Null when the image can't be opened or read. [onProgress] is called from a background thread. */
    suspend fun read(image: Uri, onProgress: (ReceiptProgress) -> Unit): ScannedReceipt?
}

/** Reads receipts on the device. Neither the image nor its text is kept or logged. */
@Singleton
class OnDeviceReceiptReader @Inject constructor(
    @ApplicationContext private val context: Context,
    private val photos: ReceiptPhotos,
    private val clock: Clock,
) : ReceiptReader {

    /** One at a time: each scan needs a lot of memory. */
    private val turn = Mutex()

    override suspend fun read(image: Uri, onProgress: (ReceiptProgress) -> Unit): ScannedReceipt? = withContext(Dispatchers.Default) {
        try {
            turn.withLock { scan(image, { ensureActive() }, onProgress) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logFailure("Reading a receipt", e)
            null
        } catch (e: OutOfMemoryError) {
            logFailure("Reading a receipt", e)
            null
        } finally {
            photos.delete(image)
        }
    }

    private fun scan(uri: Uri, checkActive: () -> Unit, onProgress: (ReceiptProgress) -> Unit): ScannedReceipt {
        val bitmap = decode(uri)
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        val image = RgbImage(bitmap.width, bitmap.height, pixels)
        val scale = minOf(1f, PREVIEW_WIDTH / bitmap.width)
        val preview = Bitmap.createScaledBitmap(bitmap, (bitmap.width * scale).toInt().coerceAtLeast(1), (bitmap.height * scale).toInt().coerceAtLeast(1), true)
        if (preview !== bitmap) bitmap.recycle()
        checkActive()
        onProgress(ReceiptProgress(preview))
        var found = emptyList<TextBox>()
        val lines = engine().use { engine ->
            engine.read(image, checkActive) { boxes, read ->
                if (read == 0) found = boxes.map { it.scaled(preview.width.toFloat() / image.width) }
                onProgress(ReceiptProgress(preview, found, read))
            }
        }
        return ScannedReceipt(ReceiptParser.parse(lines, LocalDate.now(clock)), preview)
    }

    private fun engine(): OcrEngine {
        fun asset(name: String) = context.assets.open("ocr/$name").use { it.readBytes() }
        return OcrEngine(asset("det.onnx"), asset("rec.onnx"), characterList(asset("characters.txt")))
    }

    /** Upright, opaque and at most [MAX_PIXELS]. */
    private fun decode(uri: Uri): Bitmap {
        fun open() = context.contentResolver.openInputStream(uri) ?: throw IOException("No image")
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open().use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IOException("Not an image")
        var sample = 1
        while (bounds.outWidth.toLong() / sample * (bounds.outHeight / sample) > MAX_PIXELS * 4L) sample *= 2
        val raw = open().use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
            ?: throw IOException("Not an image")
        val orientation = try {
            open().use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }
        } catch (_: IOException) {
            ExifInterface.ORIENTATION_NORMAL
        }
        val shrink = minOf(1f, sqrt(MAX_PIXELS.toFloat() / (raw.width.toFloat() * raw.height)))
        val matrix = Matrix().apply {
            postScale(shrink, shrink)
            when (orientation) {
                ExifInterface.ORIENTATION_ROTATE_90 -> postRotate(90f)
                ExifInterface.ORIENTATION_ROTATE_180 -> postRotate(180f)
                ExifInterface.ORIENTATION_ROTATE_270 -> postRotate(270f)
            }
        }
        val upright = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
        if (upright !== raw) raw.recycle()
        if (!upright.hasAlpha()) return upright
        // Text on a transparent background would otherwise be black on black.
        val opaque = Bitmap.createBitmap(upright.width, upright.height, Bitmap.Config.ARGB_8888)
        Canvas(opaque).apply { drawColor(Color.WHITE); drawBitmap(upright, 0f, 0f, null) }
        upright.recycle()
        return opaque
    }

    private companion object {
        const val MAX_PIXELS = 6_000_000
        const val PREVIEW_WIDTH = 900f
    }
}

/** Where the camera app puts a photo until it has been read. */
@Singleton
class ReceiptPhotos @Inject constructor(@ApplicationContext private val context: Context) {
    private val dir get() = File(context.cacheDir, "receipts")
    private val authority get() = "${context.packageName}.receipts"

    fun create(): Uri {
        dir.mkdirs()
        return FileProvider.getUriForFile(context, authority, File(dir, "${UUID.randomUUID()}.jpg"))
    }

    /** An authority may start with a user id: "0@app.hisaab.receipts". */
    fun owns(uri: Uri) = uri.authority?.substringAfterLast('@') == authority

    /** Does nothing for images that belong to other apps. */
    fun delete(uri: Uri) {
        if (owns(uri)) uri.lastPathSegment?.let { File(dir, File(it).name).delete() }
    }

    /** Photos never read, e.g. after a crash. Recent ones stay: the camera may be open for one right now. */
    fun deleteLeftovers() {
        val old = System.currentTimeMillis() - TimeUnit.HOURS.toMillis(1)
        dir.listFiles()?.filter { it.lastModified() < old }?.forEach { it.delete() }
    }
}

/** An image scanned here or shared by another app, waiting for the unlocked app to open the editor for it. */
@Singleton
class SharedReceipt @Inject constructor(private val photos: ReceiptPhotos) {
    val waiting = MutableStateFlow<Uri?>(null)

    /** Only content links from other apps: a file path could point into Hisaab's own storage. */
    fun offer(uri: Uri?) {
        if (uri?.scheme == "content" && !photos.owns(uri)) replace(uri)
    }

    /** A photo or image the user picked inside Hisaab. */
    fun scan(uri: Uri) = replace(uri)

    /** A photo that was still waiting, e.g. behind the app lock, won't be read any more. */
    private fun replace(uri: Uri) {
        waiting.value?.takeIf { it != uri }?.let(photos::delete)
        waiting.value = uri
    }

    fun take(): Uri? = waiting.value.also { waiting.value = null }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class ReceiptModule {
    @Binds abstract fun reader(impl: OnDeviceReceiptReader): ReceiptReader
}
