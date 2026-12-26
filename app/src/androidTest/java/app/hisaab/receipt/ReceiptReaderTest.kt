package app.hisaab.receipt

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.hisaab.core.model.Money
import app.hisaab.core.model.PaymentMethod
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** The whole path on a device: photo file, decoding, the native text recogniser, and deletion afterwards. */
@RunWith(AndroidJUnit4::class)
class ReceiptReaderTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val photos = ReceiptPhotos(context)
    private val clock = Clock.fixed(Instant.parse("2026-12-25T06:30:00Z"), ZoneId.of("Asia/Kolkata"))
    private val reader = OnDeviceReceiptReader(context, photos, clock)
    private val folder = File(context.cacheDir, "receipts")

    private fun sample(name: String) = InstrumentationRegistry.getInstrumentation().context.assets.open("receipts/$name").use { it.readBytes() }

    private fun photo(bytes: ByteArray): Uri = photos.create().also { uri -> context.contentResolver.openOutputStream(uri)!!.use { it.write(bytes) } }

    private val progress = mutableListOf<ReceiptProgress>()

    private fun read(uri: Uri) = runBlocking { reader.read(uri) { progress += it } }

    @Test fun readsAPaymentScreenAndDeletesThePhoto() {
        val started = System.nanoTime()
        val scanned = read(photo(sample("upi-light.jpg")))!!
        println("Receipt read in ${(System.nanoTime() - started) / 1_000_000} ms")
        assertEquals(Money(50_000), scanned.draft.amount)
        assertEquals(LocalDate.of(2026, 12, 24), scanned.draft.date)
        assertEquals("Sharma Kirana Store", scanned.draft.merchant)
        assertEquals(PaymentMethod.UPI, scanned.draft.paymentMethod)
        assertTrue(scanned.preview!!.width <= 900)
        assertTrue("the image is shown before any text is found", progress.first().lines.isEmpty())
        assertEquals(progress.last().lines.size, progress.last().read)
        assertTrue(progress.last().lines.all { it.centreX < scanned.preview!!.width && it.centreY < scanned.preview!!.height })
        assertTrue(folder.listFiles().isNullOrEmpty())
    }

    /** Cameras store portrait photos sideways with a note on how to turn them. */
    @Test fun turnsASidewaysPhotoUpright() {
        val upright = sample("bill-photo.jpg").let { BitmapFactory.decodeByteArray(it, 0, it.size) }
        val sideways = Bitmap.createBitmap(upright, 0, 0, upright.width, upright.height, Matrix().apply { postRotate(-90f) }, true)
        val file = File(context.cacheDir, "sideways.jpg")
        file.outputStream().use { sideways.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        ExifInterface(file.path).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
            saveAttributes()
        }
        val scanned = read(photo(file.readBytes()))!!
        file.delete()
        assertEquals(Money(28_350), scanned.draft.amount)
        assertEquals("Annapurna Restaurant", scanned.draft.merchant)
    }

    @Test fun aFileThatIsNotAnImageIsRefusedAndDeleted() {
        assertNull(read(photo("not an image".toByteArray())))
        assertTrue(folder.listFiles().isNullOrEmpty())
        assertNull(read(Uri.parse("content://app.hisaab.missing/1")))
    }
}
