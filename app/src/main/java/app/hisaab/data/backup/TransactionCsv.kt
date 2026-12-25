package app.hisaab.data.backup

import android.content.Context
import android.net.Uri
import app.hisaab.domain.reports.ReportCsv
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.math.BigDecimal
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Currency
import javax.inject.Inject

/**
 * Every transaction as CSV (RFC 4180, UTF-8 with BOM), for spreadsheets. One row per transaction, oldest first.
 * Amounts are positive decimals; the type column says which way the money went.
 */
object TransactionCsv {
    val HEADER = listOf(
        "date", "time", "type", "amount", "currency", "category", "parent_category", "account", "to_account",
        "payment_method", "merchant", "description", "notes", "status", "counted_in_month", "source", "upi_ref", "bank_ref", "group", "items",
    )

    fun write(b: Backup): String {
        val cats = b.categories.associateBy { it.id }
        val accounts = b.accounts.associateBy { it.id }
        val groups = b.groups.associateBy { it.id }
        val date = DateTimeFormatter.ISO_LOCAL_DATE
        val time = DateTimeFormatter.ofPattern("HH:mm")
        return buildString {
            append(HEADER.joinToString(",")).append("\r\n")
            b.transactions.sortedWith(compareBy({ it.occurredAt }, { it.id })).forEach { t ->
                val local = Instant.ofEpochMilli(t.occurredAt).atZone(runCatching { ZoneId.of(t.zoneId) }.getOrDefault(ZoneId.of("UTC")))
                val cat = t.categoryId?.let(cats::get)
                val parent = cat?.parentId?.let(cats::get)
                val digits = runCatching { Currency.getInstance(t.currency).defaultFractionDigits }.getOrDefault(2).coerceAtLeast(0)
                val cells = listOf(
                    date.format(local), time.format(local), t.type.name, BigDecimal.valueOf(t.amountMinor, digits).toPlainString(), t.currency,
                    cat?.name.orEmpty(), parent?.name.orEmpty(), t.accountId?.let(accounts::get)?.name.orEmpty(), t.toAccountId?.let(accounts::get)?.name.orEmpty(),
                    t.paymentMethod.name, t.merchant.orEmpty(), t.description.orEmpty(), t.notes.orEmpty(), t.status.name, t.attributedMonth,
                    t.source.name, t.upiRef.orEmpty(), t.bankRef.orEmpty(), t.groupId?.let(groups::get)?.name.orEmpty(),
                    t.lines.joinToString("; ") { l ->
                        val amount = BigDecimal.valueOf(l.amountMinor, digits).toPlainString()
                        l.name + " " + amount + (l.categoryId?.let(cats::get)?.let { " [${it.name}]" }.orEmpty())
                    },
                )
                append(cells.joinToString(",") { ReportCsv.cell(it) }).append("\r\n")
            }
        }
    }
}

/** Reads and writes backup and export files the user picked with the system file picker. */
class BackupFiles @Inject constructor(@ApplicationContext private val context: Context) {
    suspend fun write(uri: Uri, bytes: ByteArray) = write(uri) { it.write(bytes) }

    /** "wt" truncates, so replacing an existing file doesn't leave old bytes at the end. */
    suspend fun write(uri: Uri, block: (OutputStream) -> Unit) = withContext(Dispatchers.IO) {
        (context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("Couldn't open the file")).use(block)
    }

    /** Reads at most [maxBytes]; a bigger file (say a video picked by mistake) fails instead of running out of memory. */
    suspend fun read(uri: Uri, maxBytes: Long = BackupCodec.MAX_BYTES): ByteArray = withContext(Dispatchers.IO) {
        val tooLarge = { IOException("The file is too large to be a Hisaab backup") }
        val declared = runCatching { context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } }.getOrNull()
        if (declared != null && declared > maxBytes) throw tooLarge()
        (context.contentResolver.openInputStream(uri) ?: throw IOException("Couldn't open the file")).use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                if (out.size() + n > maxBytes) throw tooLarge()
                out.write(buf, 0, n)
            }
            out.toByteArray()
        }
    }

    companion object {
        /** A byte-order mark makes Excel read a CSV as UTF-8 (₹ and non-English names). */
        val BOM = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
    }
}
