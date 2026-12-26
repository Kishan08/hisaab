package app.hisaab.sms

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Telephony
import android.util.Xml
import androidx.core.content.ContextCompat
import app.hisaab.parser.SmsMessage
import org.xmlpull.v1.XmlPullParser
import java.io.InputStream
import java.io.Reader
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

object SmsPermissions {
    fun canRead(context: Context) = granted(context, Manifest.permission.READ_SMS)
    fun canReceive(context: Context) = granted(context, Manifest.permission.RECEIVE_SMS)
    private fun granted(context: Context, p: String) = ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED
    val ALL = arrayOf(Manifest.permission.RECEIVE_SMS, Manifest.permission.READ_SMS)
}

/** Reads received messages from the system inbox. Read-only: the provider is never written to. */
object InboxReader {
    /** Calls [onTotal] once, then [onMessage] for each message newer than [sinceMillis], oldest first. */
    suspend fun read(context: Context, sinceMillis: Long, onTotal: (Int) -> Unit, onMessage: suspend (SmsMessage) -> Unit) {
        val cursor = context.contentResolver.query(
            Telephony.Sms.Inbox.CONTENT_URI,
            arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE),
            "${Telephony.Sms.DATE} > ?",
            arrayOf(sinceMillis.toString()),
            "${Telephony.Sms.DATE} ASC",
        ) ?: return
        cursor.use { c ->
            onTotal(c.count)
            val a = c.getColumnIndexOrThrow(Telephony.Sms.ADDRESS)
            val b = c.getColumnIndexOrThrow(Telephony.Sms.BODY)
            val d = c.getColumnIndexOrThrow(Telephony.Sms.DATE)
            while (c.moveToNext()) {
                onMessage(SmsMessage(c.getString(a).orEmpty(), c.getString(b).orEmpty(), c.getLong(d)))
            }
        }
    }
}

/** "SMS Backup & Restore" XML: `<sms address="…" date="epochMillis" type="1" body="…"/>`. Only received (type 1) messages. */
object SmsBackupXml {
    suspend fun read(input: InputStream, onMessage: suspend (SmsMessage) -> Unit): Int {
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(input, null)
        var count = 0
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            if (parser.eventType != XmlPullParser.START_TAG || parser.name != "sms") continue
            if (parser.getAttributeValue(null, "type") != "1") continue
            val body = parser.getAttributeValue(null, "body") ?: continue
            val date = parser.getAttributeValue(null, "date")?.toLongOrNull() ?: continue
            onMessage(SmsMessage(parser.getAttributeValue(null, "address").orEmpty(), body, date))
            count++
        }
        return count
    }
}

/**
 * CSV exports of messages from other apps. Needs a header row naming a body column (body/message/text/content);
 * sender (address/sender/from/number) and date (date/time/timestamp/received) are optional.
 */
object SmsCsv {
    class FormatException(message: String) : IllegalArgumentException(message)

    private val BODY = setOf("body", "message", "text", "content", "sms", "msg")
    private val SENDER = setOf("address", "sender", "from", "number", "phone", "originator")
    private val DATE = setOf("date", "time", "timestamp", "received", "datetime", "date_received", "sent")

    suspend fun read(reader: Reader, zone: ZoneId, fallbackMillis: Long, onMessage: suspend (SmsMessage) -> Unit): Int {
        val rows = records(reader).iterator()
        if (!rows.hasNext()) throw FormatException("The file is empty")
        val header = rows.next().map { it.trim().lowercase().removePrefix("\uFEFF") }
        val bodyCol = header.indexOfFirst { it in BODY }.takeIf { it >= 0 } ?: throw FormatException("No message column found (expected a header like \"body\" or \"message\")")
        val senderCol = header.indexOfFirst { it in SENDER }
        val dateCol = header.indexOfFirst { it in DATE }
        var count = 0
        for (row in rows) {
            val body = row.getOrNull(bodyCol)?.takeIf { it.isNotBlank() } ?: continue
            val millis = row.getOrNull(dateCol)?.let { parseDate(it, zone) } ?: fallbackMillis
            onMessage(SmsMessage(row.getOrNull(senderCol).orEmpty(), body, millis))
            count++
        }
        return count
    }

    private val FORMATS = listOf("yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd HH:mm", "dd/MM/yyyy HH:mm:ss", "dd/MM/yyyy HH:mm", "dd-MM-yyyy HH:mm:ss", "dd-MM-yyyy HH:mm", "yyyy-MM-dd'T'HH:mm:ss")
        .map { DateTimeFormatter.ofPattern(it) }

    fun parseDate(raw: String, zone: ZoneId): Long? {
        val s = raw.trim()
        s.toLongOrNull()?.let { n -> return if (s.length <= 10) n * 1000 else n }
        runCatching { return Instant.parse(s).toEpochMilli() }
        for (f in FORMATS) runCatching { return LocalDateTime.parse(s, f).atZone(zone).toInstant().toEpochMilli() }
        return null
    }

    /** RFC 4180 records: quoted fields may hold commas, doubled quotes and line breaks. */
    fun records(reader: Reader): Sequence<List<String>> = sequence {
        val field = StringBuilder()
        var row = mutableListOf<String>()
        var quoted = false
        var c = reader.read()
        while (c != -1) {
            val ch = c.toChar()
            if (quoted) {
                if (ch == '"') {
                    val next = reader.read()
                    if (next == '"'.code) field.append('"') else { quoted = false; c = next; continue }
                } else {
                    field.append(ch)
                }
            } else {
                when (ch) {
                    '"' -> quoted = true
                    ',' -> { row.add(field.toString()); field.clear() }
                    '\r' -> Unit
                    '\n' -> { row.add(field.toString()); field.clear(); if (row.any { it.isNotEmpty() }) yield(row); row = mutableListOf() }
                    else -> field.append(ch)
                }
            }
            c = reader.read()
        }
        if (field.isNotEmpty() || row.isNotEmpty()) { row.add(field.toString()); if (row.any { it.isNotEmpty() }) yield(row) }
    }
}
