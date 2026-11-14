package app.hisaab.data.database

import android.content.Context
import android.database.sqlite.SQLiteDatabase as FrameworkDb
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.hisaab.core.model.Money
import app.hisaab.core.model.Transaction
import app.hisaab.data.repository.RoomTransactionRepository
import kotlinx.coroutines.runBlocking
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.SecureRandom
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

/** Runs on a device: SQLCipher's native code doesn't run on the desktop JVM. */
@RunWith(AndroidJUnit4::class)
class DatabaseEncryptionTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val name = "encryption-test.db"
    private val clock = Clock.fixed(Instant.parse("2026-11-07T06:30:00Z"), ZoneId.of("Asia/Kolkata"))
    private val file: File get() = context.getDatabasePath(name)

    @Before fun clean() = deleteAll()
    @After fun cleanUp() = deleteAll()

    private fun deleteAll() = listOf("", "-wal", "-shm", "-journal", ".encrypting").forEach { File(file.path + it).delete() }

    private fun room(key: ByteArray?): HisaabDatabase {
        val b = Room.databaseBuilder(context, HisaabDatabase::class.java, name).addCallback(SeedCallback(clock))
        if (key != null) b.openHelperFactory(SupportOpenHelperFactory(DatabaseEncryption.passphrase(key)))
        return b.build()
    }

    private fun key() = ByteArray(32).also { SecureRandom().nextBytes(it) }

    private fun insertMarker(db: HisaabDatabase) = runBlocking {
        RoomTransactionRepository(db, clock).add(
            Transaction(type = app.hisaab.core.model.TxnType.EXPENSE, amount = Money(123_45), categoryId = DefaultSeed.FOOD, merchant = "MARKER-MERCHANT", occurredAt = clock.instant(), zoneId = clock.zone),
        )
    }

    private fun closeAndCheckpoint(db: HisaabDatabase) {
        db.openHelper.writableDatabase.query("PRAGMA wal_checkpoint(TRUNCATE)").close()
        db.close()
    }

    @Test fun encryptedFileCantBeReadWithoutTheKey() {
        System.loadLibrary("sqlcipher")
        val key = key()
        val db = room(key)
        insertMarker(db)
        closeAndCheckpoint(db)

        assertFalse("header must not be the plain SQLite header", DatabaseEncryption.isPlaintext(file))
        assertFalse("merchant text must not appear in the file", String(file.readBytes(), Charsets.ISO_8859_1).contains("MARKER-MERCHANT"))
        // Android's own SQLite can't open it.
        try {
            FrameworkDb.openDatabase(file.path, null, FrameworkDb.OPEN_READONLY).use { it.rawQuery("SELECT count(*) FROM transactions", null).use { c -> c.moveToFirst() } }
            fail("plain SQLite opened the encrypted database")
        } catch (expected: Exception) {
        }
        // Nor can SQLCipher with a different key.
        try {
            val wrong = room(key())
            wrong.openHelper.readableDatabase.query("SELECT count(*) FROM transactions").close()
            wrong.close()
            fail("a wrong key opened the database")
        } catch (expected: Exception) {
        }
        // The right key reads the data.
        val again = room(key)
        assertEquals(1L, again.openHelper.readableDatabase.query("SELECT count(*) FROM transactions WHERE merchant = 'MARKER-MERCHANT'").use { it.moveToFirst(); it.getLong(0) })
        again.close()
    }

    @Test fun plainDatabaseIsMigratedWithoutLosingData() {
        val plain = room(null)
        insertMarker(plain)
        closeAndCheckpoint(plain)
        assertTrue(DatabaseEncryption.isPlaintext(file))

        val key = key()
        DatabaseEncryption.prepare(context, name, key)
        assertFalse(DatabaseEncryption.isPlaintext(file))
        assertFalse(File(file.path + ".encrypting").exists())

        val db = room(key)
        val count = db.openHelper.readableDatabase.query("SELECT count(*) FROM transactions WHERE merchant = 'MARKER-MERCHANT'").use { it.moveToFirst(); it.getLong(0) }
        assertEquals(1L, count)
        // Seeded categories came across too, and Room accepts the schema version.
        assertTrue(db.openHelper.readableDatabase.query("SELECT count(*) FROM categories").use { it.moveToFirst(); it.getLong(0) } > 10)
        db.close()
        // Running it again is a no-op.
        DatabaseEncryption.prepare(context, name, key)
    }

    @Test fun keystoreKeyIsStableAndWrapped() {
        val store = DatabaseKeyStore(context)
        val a = store.getOrCreate()
        val b = DatabaseKeyStore(context).getOrCreate()
        assertTrue(a.contentEquals(b))
        assertEquals(32, a.size)
        val onDisk = File(context.noBackupFilesDir, "db.key").readBytes()
        assertFalse("the key file must not hold the raw key", onDisk.toList().windowed(32).any { it.toByteArray().contentEquals(a) })
    }
}
