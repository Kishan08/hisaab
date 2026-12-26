package app.hisaab.data.backup

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.hisaab.core.model.Account
import app.hisaab.core.model.AccountType
import app.hisaab.core.model.Category
import app.hisaab.core.model.CategoryKind
import app.hisaab.core.model.ThemeMode
import app.hisaab.core.model.TxnType
import app.hisaab.data.DbTest
import app.hisaab.data.database.DefaultSeed
import app.hisaab.data.database.HisaabDatabase
import app.hisaab.data.database.SeedCallback
import app.hisaab.data.preferences.UserPreferencesRepository
import app.hisaab.data.repository.ReportRepository
import app.hisaab.data.repository.RoomAccountRepository
import app.hisaab.data.repository.RoomCategoryRepository
import app.hisaab.data.repository.RoomTransactionRepository
import app.hisaab.domain.analytics.AnalyticsSource
import app.hisaab.domain.repository.InsertResult
import app.hisaab.security.AppLockPolicy
import app.hisaab.testing.InMemoryDataStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate

/** Backup files and restore against real in-memory databases (clock fixed at 7 Nov 2026). */
@RunWith(AndroidJUnit4::class)
class BackupTest : DbTest() {
    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun at(d: LocalDate) = d.atTime(12, 0).atZone(zone).toInstant()

    private fun freshDb(): HisaabDatabase =
        Room.inMemoryDatabaseBuilder(context, HisaabDatabase::class.java).addCallback(SeedCallback(clock)).allowMainThreadQueries().build()

    /** A phone with an account, a custom subcategory, transactions (incl. a linked refund), a rule and a report. */
    private fun seedSource(prefs: UserPreferencesRepository): Unit = runBlocking {
        val txns = RoomTransactionRepository(db, clock)
        val cats = RoomCategoryRepository(db, clock)
        val accounts = RoomAccountRepository(db, clock)
        val acc = accounts.add(Account(name = "HDFC Savings", type = AccountType.SAVINGS, institution = "HDFC", maskLast4 = "4521", color = "BLUE", icon = "account_balance"))
        val chai = cats.add(Category(name = "Chai", kind = CategoryKind.EXPENSE, parentId = DefaultSeed.FOOD, icon = "local_cafe", color = "ORANGE"))
        val buy = (txns.add(expense(amount = 2_000_00, at = at(LocalDate.of(2026, 10, 4)), accountId = acc).copy(upiRef = "111100002222", notes = "shoes, \"red\"")) as InsertResult.Inserted).id
        txns.add(expense(amount = 500_00, at = at(LocalDate.of(2026, 10, 9)), accountId = acc, type = TxnType.REFUND).copy(linkedTxnId = buy, upiRef = "111100003333"))
        txns.add(expense(amount = 30_00, at = at(LocalDate.of(2026, 10, 10)), categoryId = chai))
        txns.add(expense(amount = 60_000_00, at = at(LocalDate.of(2026, 10, 1)), categoryId = DefaultSeed.SALARY, accountId = acc, type = TxnType.INCOME))
        txns.add(expense(amount = 450_00, at = at(LocalDate.of(2026, 11, 2))))
        app.hisaab.data.repository.RoomMerchantRuleRepository(db, clock).learn("Chai Point", chai)
        val analytics = AnalyticsSource(txns, cats, accounts, app.hisaab.data.repository.RoomTxnGroupRepository(db, clock), clock)
        ReportRepository(db, analytics, prefs, clock).ensureLastMonth()
        prefs.setThemeMode(ThemeMode.DARK)
        prefs.setReminder(5, 20 * 60)
    }

    @Test fun `backup restores into a fresh phone with the same totals, links, rules, reports and settings`() = runBlocking {
        val sourcePrefs = UserPreferencesRepository(InMemoryDataStore())
        seedSource(sourcePrefs)
        val backup = BackupManager(db, sourcePrefs, clock).create()
        val bytes = BackupCodec.encode(backup, "correct horse".toCharArray())
        // The space matters: Base64 has none, but random Base64 does spell out short words like "HDFC" now and then.
        assertFalse("protected file must not contain plain text", bytes.toString(Charsets.UTF_8).contains("HDFC Savings"))

        val target = freshDb()
        try {
            val targetPrefs = UserPreferencesRepository(InMemoryDataStore())
            val decoded = BackupCodec.decode(bytes, "correct horse".toCharArray())
            val r = BackupManager(target, targetPrefs, clock).restore(decoded)
            assertEquals(5, r.transactionsAdded)
            assertEquals(0, r.transactionsSkipped)
            assertEquals(1, r.accountsAdded)
            assertEquals(1, r.categoriesAdded) // only "Chai"; defaults matched by name
            assertEquals(1, r.reportsAdded)

            val src = db.backupDao().transactions()
            val dst = target.backupDao().transactions()
            assertEquals(src.sumOf { it.amountMinor }, dst.sumOf { it.amountMinor })
            assertEquals(src.map { it.notes }, dst.map { it.notes })
            // The refund still points to its purchase (with the new ids).
            val refund = dst.single { it.type == TxnType.REFUND }
            assertEquals(dst.single { it.upiRef == "111100002222" }.id, refund.linkedTxnId)
            // Chai stays under Food & dining.
            val chai = target.backupDao().categories().single { it.name == "Chai" }
            assertEquals(DefaultSeed.FOOD, chai.parentId)
            assertEquals(chai.id, dst.single { it.amountMinor == 30_00L }.categoryId)
            assertTrue(target.backupDao().merchantRules().any { it.categoryId == chai.id })
            assertEquals(listOf("2026-10"), target.backupDao().reports().map { it.yearMonth })
            assertEquals(ThemeMode.DARK, targetPrefs.appearance.first().themeMode)
            assertEquals(5, targetPrefs.general.first().reminderDay)

            // Restoring the same file again adds nothing.
            val again = BackupManager(target, targetPrefs, clock).restore(decoded)
            assertEquals(0, again.transactionsAdded)
            assertEquals(5, again.transactionsSkipped)
            assertEquals(0, again.accountsAdded + again.categoriesAdded + again.reportsAdded + again.rulesAdded)
            assertEquals(5, target.backupDao().transactions().size)
        } finally {
            target.close()
        }
    }

    @Test fun `restore merges with what's already on the phone`() = runBlocking {
        val prefs = UserPreferencesRepository(InMemoryDataStore())
        seedSource(prefs)
        val backup = BackupManager(db, prefs, clock).create()
        // On this phone a manual entry exists that matches one in the backup, and another that doesn't.
        val target = freshDb()
        try {
            val t = RoomTransactionRepository(target, clock)
            t.add(expense(amount = 450_00, at = at(LocalDate.of(2026, 11, 2))))
            t.add(expense(amount = 99_00, at = at(LocalDate.of(2026, 11, 3))))
            val r = BackupManager(target, UserPreferencesRepository(InMemoryDataStore()), clock).restore(backup)
            assertEquals(4, r.transactionsAdded)
            assertEquals(1, r.transactionsSkipped)
            assertEquals(6, target.backupDao().transactions().size)
        } finally {
            target.close()
        }
    }

    @Test fun `an account with a 3-digit number ending backs up and restores`() = runBlocking {
        val prefs = UserPreferencesRepository(InMemoryDataStore())
        seedSource(prefs)
        // Some SMS show only 3 digits ("Acct XX123"); the account made from them must not break every later backup.
        RoomAccountRepository(db, clock).add(Account(name = "ICICI ••123", type = AccountType.SAVINGS, institution = "ICICI", maskLast4 = "123"))
        val backup = BackupCodec.decode(BackupCodec.encode(BackupManager(db, prefs, clock).create(), null), null)
        assertTrue(backup.accounts.any { it.maskLast4 == "123" })
    }

    @Test fun `a transaction twice in one backup file is restored once`() = runBlocking {
        val prefs = UserPreferencesRepository(InMemoryDataStore())
        seedSource(prefs)
        val backup = BackupManager(db, prefs, clock).create()
        val copy = backup.transactions.first().let { it.copy(id = backup.transactions.maxOf { t -> t.id } + 1, linkedTxnId = null) }
        val doubled = backup.copy(transactions = backup.transactions + copy)
        val target = freshDb()
        try {
            val r = BackupManager(target, UserPreferencesRepository(InMemoryDataStore()), clock).restore(doubled)
            assertEquals(backup.transactions.size, r.transactionsAdded)
            assertEquals(1, r.transactionsSkipped)
        } finally {
            target.close()
        }
    }

    @Test fun `a protected backup re-saved with a byte-order mark is still recognised`() {
        val prefs = UserPreferencesRepository(InMemoryDataStore())
        seedSource(prefs)
        val backup = runBlocking { BackupManager(db, prefs, clock).create() }
        val withBom = BackupFiles.BOM + BackupCodec.encode(backup, "a long password".toCharArray())
        assertTrue(BackupCodec.isEncrypted(withBom))
        assertEquals(backup, BackupCodec.decode(withBom, "a long password".toCharArray()))
    }

    @Test fun `stored SMS text goes only into protected backups and restores by fingerprint`() = runBlocking {
        val prefs = UserPreferencesRepository(InMemoryDataStore())
        val text = "Sent Rs.250.00 From HDFC Bank A/C *4521 To ZOMATO On 07/11/26 Ref 530900000001"
        db.smsLogDao().insert(
            app.hisaab.data.database.entity.SmsLogEntity(
                sender = "HDFCBK", receivedAt = 1L, fingerprint = "fp1",
                parseResult = app.hisaab.core.model.SmsParseResult.PARSED, templateId = "hdfc", body = text,
            ),
        )
        val manager = BackupManager(db, prefs, clock)
        assertTrue(manager.create().smsMessages.isEmpty())
        val withText = manager.create(includeSmsText = true)
        assertEquals(listOf(text), withText.smsMessages.map { it.body })

        val target = freshDb()
        try {
            // The phone already saw this message (fingerprint), but without text.
            target.smsLogDao().insert(
                app.hisaab.data.database.entity.SmsLogEntity(
                    sender = "HDFCBK", receivedAt = 1L, fingerprint = "fp1",
                    parseResult = app.hisaab.core.model.SmsParseResult.PARSED, templateId = "hdfc",
                ),
            )
            val decoded = BackupCodec.decode(BackupCodec.encode(withText, "correct horse".toCharArray()), "correct horse".toCharArray())
            val r = BackupManager(target, UserPreferencesRepository(InMemoryDataStore()), clock).restore(decoded)
            assertEquals(1, r.smsTextAdded)
            assertEquals(text, target.smsLogDao().find("fp1")!!.body)
        } finally {
            target.close()
        }
    }

    @Test fun `password, tampering and version checks`() {
        val prefs = UserPreferencesRepository(InMemoryDataStore())
        seedSource(prefs)
        val backup = runBlocking { BackupManager(db, prefs, clock).create() }
        val locked = BackupCodec.encode(backup, "a long password".toCharArray())
        assertTrue(BackupCodec.isEncrypted(locked))
        assertThrows(PasswordRequiredException::class.java) { BackupCodec.decode(locked, null) }
        assertThrows(WrongPasswordException::class.java) { BackupCodec.decode(locked, "wrong password".toCharArray()) }
        // Same password, different salt and IV each time.
        assertNotEquals(locked.toString(Charsets.UTF_8), BackupCodec.encode(backup, "a long password".toCharArray()).toString(Charsets.UTF_8))
        // Flipping a ciphertext character is detected (GCM tag), never silently accepted.
        val text = locked.toString(Charsets.UTF_8)
        val i = text.indexOf("\"ciphertext\":\"") + 20
        val tampered = text.substring(0, i) + (if (text[i] == 'A') 'B' else 'A') + text.substring(i + 1)
        assertThrows(WrongPasswordException::class.java) { BackupCodec.decode(tampered.toByteArray(), "a long password".toCharArray()) }
        assertThrows(IllegalArgumentException::class.java) { BackupCodec.encode(backup, "short".toCharArray()) }

        val plain = BackupCodec.encode(backup, null)
        assertFalse(BackupCodec.isEncrypted(plain))
        assertEquals(backup, BackupCodec.decode(plain, null))
        val newer = BackupCodec.json.encodeToString(Backup.serializer(), backup.copy(version = 99)).toByteArray()
        assertTrue(assertThrows(BackupException::class.java) { BackupCodec.decode(newer, null) }.message!!.contains("newer version"))
        assertThrows(BackupException::class.java) { BackupCodec.decode("{\"hello\":1}".toByteArray(), null) }
        assertThrows(BackupException::class.java) { BackupCodec.decode("not json".toByteArray(), null) }
    }

    @Test fun `validation rejects broken references and values before writing anything`() {
        val prefs = UserPreferencesRepository(InMemoryDataStore())
        seedSource(prefs)
        val b = runBlocking { BackupManager(db, prefs, clock).create() }
        fun rejects(bad: Backup, words: String) {
            val e = assertThrows(BackupException::class.java) { BackupValidator.validate(bad) }
            assertTrue("${e.message} should mention $words", e.message!!.contains(words))
        }
        val t = b.transactions.first()
        rejects(b.copy(transactions = b.transactions + t.copy(id = 999, categoryId = 424242)), "missing category")
        rejects(b.copy(transactions = b.transactions + t.copy(id = 999, amountMinor = 0)), "zero or less")
        rejects(b.copy(transactions = b.transactions + t.copy(id = 999, attributedMonth = "2026-13")), "invalid month")
        rejects(b.copy(transactions = b.transactions + t), "share an id")
        val huge = BackupBillLine(name = "Rice", kind = app.hisaab.core.model.BillLineKind.ITEM, amountMinor = Long.MAX_VALUE)
        rejects(b.copy(transactions = b.transactions + t.copy(id = 999, lines = listOf(huge))), "impossible amount")
        rejects(b.copy(accounts = b.accounts.map { it.copy(maskLast4 = "12AB") }), "number ending")
        rejects(b.copy(preferences = b.preferences.copy(reminderDay = 31)), "reminder")
        // Nothing was written by a rejected restore.
        val before = db.backupDao().let { runBlocking { it.transactions().size } }
        assertThrows(BackupException::class.java) {
            runBlocking { BackupManager(db, prefs, clock).restore(b.copy(transactions = b.transactions + t.copy(id = 999, amountMinor = -5))) }
        }
        assertEquals(before, runBlocking { db.backupDao().transactions().size })
    }

    @Test fun `transactions csv`() {
        val prefs = UserPreferencesRepository(InMemoryDataStore())
        seedSource(prefs)
        val csv = TransactionCsv.write(runBlocking { BackupManager(db, prefs, clock).create() })
        val lines = csv.trimEnd().split("\r\n")
        assertEquals(TransactionCsv.HEADER.joinToString(","), lines.first())
        assertEquals(6, lines.size)
        assertTrue(lines[1], lines[1].startsWith("2026-10-01,12:00,INCOME,60000.00,INR,Salary,,HDFC Savings,"))
        assertTrue(lines.any { it.contains("\"shoes, \"\"red\"\"\"") })
        assertTrue(lines.any { it.contains(",Chai,Food & dining,") })
    }

    @Test fun `groups back up, restore matched by name, and version 1 files still restore`() = runBlocking {
        val prefs = UserPreferencesRepository(InMemoryDataStore())
        seedSource(prefs)
        val groups = app.hisaab.data.repository.RoomTxnGroupRepository(db, clock)
        val dmart = groups.add(app.hisaab.core.model.TxnGroup(name = "DMart", icon = "local_mall", color = "GREEN"))
        val txns = app.hisaab.data.repository.RoomTransactionRepository(db, clock)
        val first = txns.observeAll().first().first()
        txns.update(first.copy(groupId = dmart))

        val backup = BackupManager(db, prefs, clock).create()
        assertEquals(Backup.VERSION, backup.version)
        assertEquals(listOf("DMart"), backup.groups.map { it.name })
        assertEquals(1, backup.transactions.count { it.groupId == backup.groups.single().id })
        assertTrue(TransactionCsv.write(backup).lines().any { it.trimEnd().endsWith(",DMart,") })

        // A missing group reference is rejected before anything is written.
        val bad = backup.copy(transactions = backup.transactions.map { it.copy(groupId = 4242) })
        assertTrue(assertThrows(BackupException::class.java) { BackupValidator.validate(bad) }.message!!.contains("missing group"))

        val target = freshDb()
        try {
            // The target already has a group of the same name (other case): it's reused, not duplicated.
            val targetGroups = app.hisaab.data.repository.RoomTxnGroupRepository(target, clock)
            val existing = targetGroups.add(app.hisaab.core.model.TxnGroup(name = "dmart", icon = "folder", color = "BLUE"))
            val r = BackupManager(target, UserPreferencesRepository(InMemoryDataStore()), clock).restore(backup)
            assertEquals(0, r.groupsAdded)
            val restored = target.backupDao().transactions().filter { it.groupId != null }
            assertEquals(1, restored.size)
            assertEquals(existing, restored.single().groupId)
        } finally {
            target.close()
        }

        // A version 1 file has no groups at all.
        val v1 = BackupCodec.json.encodeToString(Backup.serializer(), backup.copy(version = 1, groups = emptyList(), transactions = backup.transactions.map { it.copy(groupId = null) }))
            .replace(",\"groups\":[]", "").replace(",\"groupId\":null", "")
        val decoded = BackupCodec.decode(v1.toByteArray(), null)
        val old = freshDb()
        try {
            val r = BackupManager(old, UserPreferencesRepository(InMemoryDataStore()), clock).restore(decoded)
            assertEquals(backup.transactions.size, r.transactionsAdded)
            assertEquals(0, old.backupDao().groups().size)
        } finally {
            old.close()
        }
    }

    @Test fun `app lock policy`() {
        val t0 = 1_000_000L
        assertFalse(AppLockPolicy.shouldLock(false, false, null, t0, 60))
        assertTrue("first open", AppLockPolicy.shouldLock(true, false, null, t0, 60))
        assertFalse("never left", AppLockPolicy.shouldLock(true, true, null, t0, 60))
        assertFalse("back within the timeout", AppLockPolicy.shouldLock(true, true, t0, t0 + 59_999, 60))
        assertTrue("away for the timeout", AppLockPolicy.shouldLock(true, true, t0, t0 + 60_000, 60))
        assertTrue("lock at once", AppLockPolicy.shouldLock(true, true, t0, t0 + 1, 0))
    }
}
