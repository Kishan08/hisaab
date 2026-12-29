package app.hisaab.data.backup

import app.hisaab.core.model.AccountType
import app.hisaab.core.model.BillLine
import app.hisaab.core.model.BillLineKind
import app.hisaab.core.model.CategoryKind
import app.hisaab.core.model.MatchType
import app.hisaab.core.model.PaymentMethod
import app.hisaab.core.model.RuleOrigin
import app.hisaab.core.model.ThemeMode
import app.hisaab.core.model.TxnDetail
import app.hisaab.core.model.TxnSource
import app.hisaab.core.model.TxnStatus
import app.hisaab.core.model.TxnType
import kotlinx.serialization.SerialName
import app.hisaab.core.model.SmsParseResult
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.SecureRandom
import java.time.YearMonth
import java.time.ZoneId
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * A full Hisaab backup (documented in docs/BACKUP_FORMAT.md). Ids are the ids at backup time and are only used to
 * link rows inside the file; restoring gives rows new ids. Money is minor units (Long), times are epoch millis UTC.
 */
@Serializable
data class Backup(
    val format: String = FORMAT,
    val version: Int = VERSION,
    val createdAtMillis: Long,
    val appVersion: String,
    val preferences: BackupPreferences,
    val accounts: List<BackupAccount> = emptyList(),
    val categories: List<BackupCategory> = emptyList(),
    val transactions: List<BackupTransaction> = emptyList(),
    val merchantRules: List<BackupMerchantRule> = emptyList(),
    val parserRules: List<BackupParserRule> = emptyList(),
    val reports: List<BackupReport> = emptyList(),
    val reminders: List<BackupReminder> = emptyList(),
    /** Stored bank SMS. Only in password-protected backups; empty otherwise. */
    val smsMessages: List<BackupSms> = emptyList(),
    /** Version 2. Missing in version 1 files. */
    val groups: List<BackupGroup> = emptyList(),
    /** Version 3. Missing in older files. */
    val recurring: List<BackupRecurringRule> = emptyList(),
    /** Version 5. Missing in older files. */
    val budgets: List<BackupBudget> = emptyList(),
) {
    companion object {
        const val FORMAT = "hisaab-backup"
        /**
         * 2 adds groups (transactions' groupId). 3 adds recurring rules, transactions' recurring link and the
         * categories' investment flag. 4 adds the items of a bill. 5 adds budgets. Older files still restore.
         */
        const val VERSION = 5
    }
}

@Serializable
data class BackupPreferences(
    val themeMode: ThemeMode,
    val dynamicColor: Boolean,
    val currency: String,
    val notificationsEnabled: Boolean,
    val reminderDay: Int,
    val reminderMinuteOfDay: Int,
    /** Version 5. Null in older files, which leave the setting on the phone alone. */
    val budgetAlerts: Boolean? = null,
)

@Serializable
data class BackupAccount(
    val id: Long,
    val name: String,
    val type: AccountType,
    val institution: String? = null,
    val maskLast4: String? = null,
    val openingBalanceMinor: Long = 0,
    val openingBalanceDate: Long? = null,
    val currency: String,
    val color: String,
    val icon: String,
    val isArchived: Boolean = false,
    val createdAt: Long,
    val updatedAt: Long,
)

@Serializable
data class BackupCategory(
    val id: Long,
    val name: String,
    val kind: CategoryKind,
    val parentId: Long? = null,
    val icon: String,
    val color: String,
    val isDefault: Boolean = false,
    val isArchived: Boolean = false,
    val sortOrder: Int = 0,
    val createdAt: Long,
    /** Version 3. */
    val isInvestment: Boolean = false,
)

@Serializable
data class BackupTransaction(
    val id: Long,
    val type: TxnType,
    val detail: TxnDetail,
    val amountMinor: Long,
    val currency: String,
    val categoryId: Long? = null,
    val accountId: Long? = null,
    val toAccountId: Long? = null,
    val paymentMethod: PaymentMethod,
    val merchant: String? = null,
    val description: String? = null,
    val notes: String? = null,
    val occurredAt: Long,
    val zoneId: String,
    val attributedMonth: String,
    val source: TxnSource,
    val status: TxnStatus,
    val confidence: Int? = null,
    val upiRef: String? = null,
    val bankRef: String? = null,
    val smsFingerprint: String? = null,
    val smsSender: String? = null,
    val linkedTxnId: Long? = null,
    val createdAt: Long,
    val updatedAt: Long,
    /** Version 2. */
    val groupId: Long? = null,
    /** Version 3: the recurring rule (an id in this file) that logged it, and the month ("yyyy-MM"). */
    val recurringRuleId: Long? = null,
    val recurringMonth: String? = null,
    /** Version 4: the items, tax and charges of a bill, in order. */
    val lines: List<BackupBillLine> = emptyList(),
)

/** Version 4. Without a [categoryId] the line belongs to the transaction's category. A discount is negative. */
@Serializable
data class BackupBillLine(
    val name: String,
    val kind: BillLineKind,
    val amountMinor: Long,
    val quantityMilli: Long? = null,
    val categoryId: Long? = null,
)

/** Version 3. [amounts] maps "yyyy-MM" to the amount from that month on. */
@Serializable
data class BackupRecurringRule(
    val id: Long,
    val name: String,
    val type: TxnType,
    val categoryId: Long,
    val accountId: Long? = null,
    val paymentMethod: PaymentMethod,
    val merchant: String? = null,
    val notes: String? = null,
    val groupId: Long? = null,
    val dayOfMonth: Int,
    val countInNextMonth: Boolean = false,
    val startMonth: String,
    val endMonth: String? = null,
    val postedThrough: String? = null,
    val isPaused: Boolean = false,
    val currency: String,
    val createdAt: Long,
    val updatedAt: Long,
    val amounts: Map<String, Long>,
)

/** Version 5. [categoryId] null is the overall budget. */
@Serializable
data class BackupBudget(val categoryId: Long? = null, val limitMinor: Long)

@Serializable
data class BackupGroup(
    val id: Long,
    val name: String,
    val icon: String,
    val color: String,
    val isArchived: Boolean = false,
    val sortOrder: Int = 0,
    val createdAt: Long,
)

@Serializable
data class BackupMerchantRule(
    val pattern: String,
    val matchType: MatchType,
    val categoryId: Long,
    val displayName: String? = null,
    val origin: RuleOrigin,
    val priority: Int,
    val hitCount: Int = 0,
    val updatedAt: Long,
)

@Serializable
data class BackupParserRule(
    val name: String,
    val senderRegex: String,
    val bodyRegex: String,
    val fieldMapJson: String,
    val txnTypeHint: TxnType? = null,
    val enabled: Boolean,
    val createdAt: Long,
)

@Serializable
data class BackupReport(
    val yearMonth: String,
    val revision: Int,
    val generatedAt: Long,
    val isCurrent: Boolean,
    val schemaVersion: Int,
    /** The frozen report JSON exactly as saved. */
    val payloadJson: String,
)

@Serializable
data class BackupSms(
    val sender: String,
    val receivedAt: Long,
    val fingerprint: String,
    val parseResult: SmsParseResult,
    val templateId: String? = null,
    val body: String,
    val rejectReason: String? = null,
)

@Serializable
data class BackupReminder(val yearMonth: String, val dismissedAt: Long? = null, val snoozedUntil: Long? = null, val notifiedAt: Long? = null)

/** Password-protected backup: the backup JSON encrypted with AES-256-GCM, key from PBKDF2-HMAC-SHA256. */
@Serializable
data class EncryptedBackup(
    val format: String = FORMAT,
    val version: Int = 1,
    val kdf: String = "PBKDF2WithHmacSHA256",
    val iterations: Int,
    val salt: String,
    val iv: String,
    @SerialName("ciphertext") val cipherText: String,
) {
    companion object {
        const val FORMAT = "hisaab-backup-encrypted"
    }
}

class BackupException(message: String, cause: Throwable? = null) : Exception(message, cause)
class WrongPasswordException : Exception("Wrong password")
class PasswordRequiredException : Exception("This backup is protected with a password")

object BackupCodec {
    val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = false }
    const val ITERATIONS = 310_000
    const val MIN_PASSWORD = 8

    fun encode(backup: Backup, password: CharArray?): ByteArray {
        val plain = json.encodeToString(Backup.serializer(), backup).toByteArray(Charsets.UTF_8)
        if (password == null) return plain
        require(password.size >= MIN_PASSWORD) { "Use at least $MIN_PASSWORD characters" }
        val rnd = SecureRandom()
        val salt = ByteArray(16).also(rnd::nextBytes)
        val iv = ByteArray(12).also(rnd::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, deriveKey(password, salt, ITERATIONS), GCMParameterSpec(128, iv))
        // Binding the header into the tag stops anyone swapping the salt or iteration count unnoticed.
        cipher.updateAAD(EncryptedBackup.FORMAT.toByteArray())
        val b64 = Base64.getEncoder()
        val env = EncryptedBackup(iterations = ITERATIONS, salt = b64.encodeToString(salt), iv = b64.encodeToString(iv), cipherText = b64.encodeToString(cipher.doFinal(plain)))
        return json.encodeToString(EncryptedBackup.serializer(), env).toByteArray(Charsets.UTF_8)
    }

    /** Whether [bytes] is a password-protected backup (so the UI can ask for the password). */
    fun isEncrypted(bytes: ByteArray): Boolean = runCatching {
        json.decodeFromString(EncryptedBackup.serializer(), text(bytes)).format == EncryptedBackup.FORMAT
    }.getOrDefault(false)

    /** UTF-8 text without the byte-order mark some editors add when re-saving a file. */
    private fun text(bytes: ByteArray) = bytes.toString(Charsets.UTF_8).removePrefix("\uFEFF")

    /** Reads and validates a backup file. Throws [BackupException], [PasswordRequiredException] or [WrongPasswordException]. */
    fun decode(bytes: ByteArray, password: CharArray?): Backup {
        if (bytes.size > MAX_BYTES) throw BackupException("The file is too large to be a Hisaab backup")
        val text = text(bytes)
        val plain = if (isEncrypted(bytes)) {
            password ?: throw PasswordRequiredException()
            val env = json.decodeFromString(EncryptedBackup.serializer(), text)
            if (env.version != 1 || env.kdf != "PBKDF2WithHmacSHA256" || env.iterations !in 10_000..MAX_ITERATIONS) {
                throw BackupException("This protected backup uses settings this version doesn't support")
            }
            val d = Base64.getDecoder()
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            try {
                cipher.init(Cipher.DECRYPT_MODE, deriveKey(password, d.decode(env.salt), env.iterations), GCMParameterSpec(128, d.decode(env.iv)))
                cipher.updateAAD(EncryptedBackup.FORMAT.toByteArray())
                cipher.doFinal(d.decode(env.cipherText)).toString(Charsets.UTF_8)
            } catch (e: AEADBadTagException) {
                throw WrongPasswordException()
            } catch (e: IllegalArgumentException) {
                throw BackupException("The protected backup is damaged", e)
            }
        } else {
            text
        }
        val backup = try {
            json.decodeFromString(Backup.serializer(), plain)
        } catch (e: Exception) {
            throw BackupException("This isn't a Hisaab backup, or the file is damaged", e)
        }
        BackupValidator.validate(backup)
        return backup
    }

    private fun deriveKey(password: CharArray, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, iterations, 256)
        try {
            return SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    const val MAX_BYTES = 200L * 1024 * 1024

    /** A crafted file could otherwise ask for minutes of key derivation on a phone. */
    private const val MAX_ITERATIONS = 2_000_000
}

/** Checks a decoded backup before anything is written. Every problem is reported in plain words. */
object BackupValidator {
    /** What [app.hisaab.data.database.normalizeMask] stores: up to the last 4 digits (SMS sometimes show only 3). */
    private val MASK = Regex("\\d{1,4}")

    fun validate(b: Backup) {
        fun fail(msg: String): Nothing = throw BackupException(msg)
        if (b.format != Backup.FORMAT) fail("This isn't a Hisaab backup")
        if (b.version > Backup.VERSION) fail("This backup was made by a newer version of Hisaab. Update the app to restore it.")
        if (b.version < 1) fail("Unknown backup version")
        val p = b.preferences
        if (p.reminderDay !in 1..28 || p.reminderMinuteOfDay !in 0 until 24 * 60) fail("The reminder setting in the backup is invalid")
        if (!isCurrency(p.currency)) fail("Unknown currency ${p.currency}")

        val accountIds = b.accounts.map { it.id }
        if (accountIds.size != accountIds.toSet().size) fail("Two accounts share an id")
        b.accounts.forEach { a ->
            if (a.name.isBlank()) fail("An account has no name")
            if (a.maskLast4 != null && !a.maskLast4.matches(MASK)) fail("Account \"${a.name}\" has an invalid number ending")
            if (!isCurrency(a.currency)) fail("Account \"${a.name}\" has an unknown currency")
        }

        val cats = b.categories.associateBy { it.id }
        if (cats.size != b.categories.size) fail("Two categories share an id")
        b.categories.forEach { c ->
            if (c.name.isBlank()) fail("A category has no name")
            if (c.parentId != null) {
                val parent = cats[c.parentId] ?: fail("Category \"${c.name}\" points to a missing parent")
                if (parent.parentId != null) fail("Category \"${c.name}\" is nested more than one level")
                if (parent.kind != c.kind) fail("Category \"${c.name}\" and its parent are different kinds")
            }
        }

        val groupIds = b.groups.map { it.id }.toSet()
        if (groupIds.size != b.groups.size) fail("Two groups share an id")
        if (b.groups.any { it.name.isBlank() }) fail("A group has no name")
        if (b.groups.map { it.name.trim().lowercase() }.toSet().size != b.groups.size) fail("Two groups share a name")

        val txnIds = HashSet<Long>()
        val accSet = accountIds.toSet()
        b.transactions.forEach { t ->
            if (!txnIds.add(t.id)) fail("Two transactions share an id")
            if (t.amountMinor <= 0) fail("A transaction has an amount of zero or less")
            if (!isCurrency(t.currency)) fail("A transaction has an unknown currency")
            if (runCatching { YearMonth.parse(t.attributedMonth) }.isFailure) fail("A transaction has an invalid month")
            if (runCatching { ZoneId.of(t.zoneId) }.isFailure) fail("A transaction has an unknown time zone")
            t.categoryId?.let { id -> if (id !in cats) fail("A transaction points to a missing category") }
            t.accountId?.let { id -> if (id !in accSet) fail("A transaction points to a missing account") }
            t.toAccountId?.let { id -> if (id !in accSet) fail("A transfer points to a missing account") }
            t.groupId?.let { id -> if (id !in groupIds) fail("A transaction points to a missing group") }
            t.lines.forEach { l ->
                if (l.name.isBlank()) fail("An item has no name")
                if (l.amountMinor !in -BillLine.MAX_MINOR..BillLine.MAX_MINOR) fail("An item has an impossible amount")
                if (l.categoryId != null && cats[l.categoryId]?.kind != CategoryKind.EXPENSE) fail("An item points to a missing category")
            }
            if (t.confidence != null && t.confidence !in 0..100) fail("A transaction has an invalid confidence")
        }
        val ruleIds = HashSet<Long>()
        b.recurring.forEach { r ->
            if (!ruleIds.add(r.id)) fail("Two recurring entries share an id")
            if (r.name.isBlank()) fail("A recurring entry has no name")
            if (r.type != TxnType.EXPENSE && r.type != TxnType.INCOME) fail("Recurring \"${r.name}\" isn't an expense or income")
            if (r.categoryId !in cats) fail("Recurring \"${r.name}\" points to a missing category")
            r.accountId?.let { id -> if (id !in accSet) fail("Recurring \"${r.name}\" points to a missing account") }
            r.groupId?.let { id -> if (id !in groupIds) fail("Recurring \"${r.name}\" points to a missing group") }
            if (r.dayOfMonth !in 1..31) fail("Recurring \"${r.name}\" has an invalid day")
            if (!isCurrency(r.currency)) fail("Recurring \"${r.name}\" has an unknown currency")
            val months = listOfNotNull(r.startMonth, r.endMonth, r.postedThrough) + r.amounts.keys
            if (months.any { runCatching { YearMonth.parse(it) }.isFailure }) fail("Recurring \"${r.name}\" has an invalid month")
            if (r.endMonth != null && r.endMonth < r.startMonth) fail("Recurring \"${r.name}\" ends before it starts")
            if (r.amounts.isEmpty() || r.amounts.values.any { it <= 0 }) fail("Recurring \"${r.name}\" has an invalid amount")
        }
        b.transactions.forEach { t ->
            t.recurringRuleId?.let { if (it !in ruleIds) fail("A transaction points to a missing recurring entry") }
            if (t.recurringMonth != null && runCatching { YearMonth.parse(t.recurringMonth) }.isFailure) fail("A transaction has an invalid month")
        }
        if (b.budgets.any { it.limitMinor <= 0 }) fail("A budget has an amount of zero or less")
        if (b.budgets.any { it.categoryId != null && cats[it.categoryId]?.kind != CategoryKind.EXPENSE }) fail("A budget points to a missing category")
        if (b.budgets.distinctBy { it.categoryId }.size != b.budgets.size) fail("Two budgets are for the same category")
        b.merchantRules.forEach { if (it.categoryId !in cats) fail("A merchant rule points to a missing category") }
        b.parserRules.forEach { r ->
            if (runCatching { Regex(r.senderRegex); Regex(r.bodyRegex) }.isFailure) fail("Custom rule \"${r.name}\" has an invalid pattern")
        }
        val revisions = HashSet<Pair<String, Int>>()
        b.reports.forEach { r ->
            if (runCatching { YearMonth.parse(r.yearMonth) }.isFailure) fail("A report has an invalid month")
            if (!revisions.add(r.yearMonth to r.revision)) fail("A report revision appears twice")
        }
        b.reminders.forEach { if (runCatching { YearMonth.parse(it.yearMonth) }.isFailure) fail("A reminder has an invalid month") }
    }

    private fun isCurrency(code: String) = runCatching { java.util.Currency.getInstance(code) }.isSuccess
}
