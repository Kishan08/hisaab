package app.hisaab.data.database

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import net.zetetic.database.sqlcipher.SQLiteConnection
import net.zetetic.database.sqlcipher.SQLiteDatabase
import net.zetetic.database.sqlcipher.SQLiteDatabaseHook
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The database key. A random 256-bit key is made once and stored in `no_backup/db.key`, encrypted with an AES-GCM key
 * that lives in Android Keystore and can't be exported. Without that Keystore entry the file is useless, so a copy of
 * the app's files alone can't open the database.
 *
 * The Keystore key doesn't require the screen to be unlocked: SMS and reminders need the database in the background.
 * Uninstalling deletes the Keystore entry, so the user-made backups in Settings are the only way to move data.
 */
class DatabaseKeyStore(private val context: Context) {
    private val file: File get() = File(context.noBackupFilesDir, KEY_FILE)

    /** Whether a key was already made (a database encrypted with it may exist). */
    fun exists(): Boolean = file.exists()

    /** The 32-byte database key, made on first use. */
    @Synchronized
    fun getOrCreate(): ByteArray {
        if (file.exists()) {
            val blob = file.readBytes()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, keystoreKey(create = false), GCMParameterSpec(128, blob, 0, IV_LEN))
            return cipher.doFinal(blob, IV_LEN, blob.size - IV_LEN)
        }
        val key = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, keystoreKey(create = true))
        val iv = cipher.iv
        check(iv.size == IV_LEN) { "unexpected IV length" }
        val tmp = File(file.parentFile, "$KEY_FILE.tmp")
        tmp.writeBytes(iv + cipher.doFinal(key))
        check(tmp.renameTo(file)) { "couldn't save the database key" }
        return key
    }

    private fun keystoreKey(create: Boolean): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        check(create) { "The database key is missing from Android Keystore" }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val ALIAS = "hisaab_database_key"
        private const val KEY_FILE = "db.key"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_LEN = 12
    }
}

/** SQLCipher setup: loading the native library and moving an older unencrypted database into an encrypted one. */
object DatabaseEncryption {
    private const val TAG = "HisaabDb"
    private val SQLITE_HEADER = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)

    /** SQLCipher's raw-key form: the 32 bytes are used directly, without a slow password derivation. */
    fun passphrase(key: ByteArray): ByteArray = rawKeyLiteral(key).toByteArray(Charsets.US_ASCII)

    private fun rawKeyLiteral(key: ByteArray): String = "x'" + key.joinToString("") { "%02X".format(it) } + "'"

    /** True when [file] is an ordinary, unencrypted SQLite database. An encrypted file starts with random bytes. */
    fun isPlaintext(file: File): Boolean {
        if (!file.exists() || file.length() < SQLITE_HEADER.size) return false
        val head = ByteArray(SQLITE_HEADER.size)
        file.inputStream().use { if (it.read(head) != head.size) return false }
        return head.contentEquals(SQLITE_HEADER)
    }

    /**
     * Gets the database file ready to open with [key]. Loads SQLCipher and, if the file is still unencrypted
     * (installs from before encryption), copies it into an encrypted file and replaces it. If copying fails the
     * original file is left untouched.
     */
    fun prepare(context: Context, name: String, key: ByteArray) {
        System.loadLibrary("sqlcipher")
        val file = context.getDatabasePath(name)
        if (!isPlaintext(file)) return
        val tmp = File(file.parentFile, "$name.encrypting")
        tmp.delete()
        var expectedRows = -1L
        var failure: Throwable? = null
        // Everything runs in postKey on the one primary connection, so ATTACH, export and DETACH share it
        // (statements sent through the database object can land on different pooled connections).
        val hook = object : SQLiteDatabaseHook {
            override fun preKey(connection: SQLiteConnection) = Unit
            override fun postKey(connection: SQLiteConnection) {
                if (!connection.isPrimaryConnection || expectedRows >= 0 || failure != null) return
                try {
                    val version = connection.executeForLong("PRAGMA user_version", null, null)
                    // The path is our own app directory and the key is hex, so neither can break out of the quotes.
                    connection.execute("ATTACH DATABASE '${tmp.path}' AS encrypted KEY \"${rawKeyLiteral(key)}\"", null, null)
                    connection.executeForString("SELECT sqlcipher_export('encrypted')", null, null)
                    connection.execute("PRAGMA encrypted.user_version = $version", null, null)
                    connection.execute("DETACH DATABASE encrypted", null, null)
                    expectedRows = connection.executeForLong("SELECT COUNT(*) FROM transactions", null, null)
                } catch (t: Throwable) {
                    failure = t
                }
            }
        }
        // ATTACH uses the main database's open flags, so CREATE is needed for it to make the new file.
        SQLiteDatabase.openDatabase(file.path, "", null, SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.CREATE_IF_NECESSARY, null, hook).close()
        failure?.let { tmp.delete(); throw IllegalStateException("Couldn't encrypt the database; the original was kept", it) }
        // Only replace the original once the copy opens with the key and holds the same data.
        val copy = SQLiteDatabase.openDatabase(tmp.path, passphrase(key), null, SQLiteDatabase.OPEN_READWRITE, null, null)
        val ok = try {
            copy.version > 0 && countRows(copy, "transactions") == expectedRows
        } finally {
            copy.close()
        }
        if (!ok) {
            tmp.delete()
            error("Encrypted copy didn't match; the original database was kept")
        }
        // The original is never deleted on its own: rename replaces it in one step, so a crash at any point leaves
        // either the plain database (and this runs again) or the encrypted one. Its side files are already
        // checkpointed by the close above and must go first, or SQLite would apply a stale WAL to the new file.
        listOf("-wal", "-shm", "-journal").forEach { File(file.path + it).delete() }
        check(tmp.renameTo(file)) { "couldn't replace the database with the encrypted copy" }
        Log.i(TAG, "Database encrypted")
    }

    private fun countRows(db: SQLiteDatabase, table: String): Long =
        db.rawQuery("SELECT COUNT(*) FROM $table").use { if (it.moveToFirst()) it.getLong(0) else -1 }
}
