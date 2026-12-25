package app.hisaab.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.hisaab.core.model.BillLine
import app.hisaab.core.model.BillLineKind
import app.hisaab.core.model.InvalidTransactionException
import app.hisaab.core.model.Money
import app.hisaab.core.model.TxnType
import app.hisaab.data.backup.Backup
import app.hisaab.data.backup.BackupCodec
import app.hisaab.data.backup.BackupException
import app.hisaab.data.backup.BackupManager
import app.hisaab.data.backup.TransactionCsv
import app.hisaab.data.database.DefaultSeed
import app.hisaab.data.preferences.UserPreferencesRepository
import app.hisaab.data.repository.RoomCategoryRepository
import app.hisaab.data.repository.RoomTransactionRepository
import app.hisaab.domain.repository.InUseException
import app.hisaab.domain.repository.InsertResult
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BillLinesTest : DbTest() {
    private val txns by lazy { RoomTransactionRepository(db, clock) }
    private val cats by lazy { RoomCategoryRepository(db, clock) }
    private val lines = listOf(
        BillLine("Rice", Money(30_000), quantityMilli = 2_000),
        BillLine("Mop", Money(20_000), categoryId = DefaultSeed.SHOPPING),
        BillLine("Tax", Money(2_500), BillLineKind.TAX, DefaultSeed.TAXES),
    )

    private suspend fun add(l: List<BillLine> = lines, merchant: String = "Swiggy") =
        (txns.add(expense(52_500).copy(lines = l, merchant = merchant)) as InsertResult.Inserted).id

    @Test fun `items are saved in order, replaced on edit and deleted with their expense`() = runBlocking {
        val id = add()
        assertEquals(lines, txns.get(id)!!.lines)
        assertEquals(lines, txns.observeAll().first().single().lines)
        val changed = lines.reversed().drop(1)
        txns.update(txns.get(id)!!.copy(lines = changed))
        assertEquals(changed, txns.observe(id).first()!!.lines)
        txns.delete(id)
        assertEquals(0, db.backupDao().lines().size)
    }

    @Test fun `an item needs an existing expense category`() {
        listOf(9_999L, DefaultSeed.SALARY).forEach { bad ->
            assertThrows(InvalidTransactionException::class.java) { runBlocking { add(listOf(BillLine("Rice", Money(1), categoryId = bad))) } }
        }
        assertEquals(0, runBlocking { txns.observeAll().first() }.size)
    }

    @Test fun `a category used only by an item is in use, and moving it moves the item`() = runBlocking {
        val id = add()
        assertEquals(1, cats.transactionCount(DefaultSeed.TAXES))
        assertThrows(InUseException::class.java) { runBlocking { cats.delete(DefaultSeed.TAXES) } }
        cats.reassignAndDelete(DefaultSeed.TAXES, DefaultSeed.FOOD)
        assertEquals(DefaultSeed.FOOD, txns.get(id)!!.lines.last().categoryId)
    }

    @Test fun `an item's category is learned from the same shop first, then from others`() = runBlocking {
        add(listOf(BillLine("Rice", Money(100), categoryId = DefaultSeed.SHOPPING), BillLine("Soap", Money(100))), merchant = "D Mart")
        val h = txns.entryHistory()
        fun category(name: String, shop: String, kind: BillLineKind = BillLineKind.ITEM) = h.lineCategory(BillLine(name, Money(1), kind), shop, DefaultSeed.TAXES)
        assertEquals(DefaultSeed.SHOPPING, category("RICE.", "d mart"))
        assertEquals(DefaultSeed.SHOPPING, category("Rice", "Corner shop"))
        assertNull("left in the bill's category", category("Soap", "D Mart"))
        assertNull(category("Milk", "D Mart"))
        assertEquals(DefaultSeed.TAXES, category("Tax", "D Mart", BillLineKind.TAX))
        // The user moves tax to the bill's own category for this shop only.
        add(listOf(BillLine("Tax", Money(100), BillLineKind.TAX)), merchant = "D Mart")
        val after = txns.entryHistory()
        assertNull(after.lineCategory(BillLine("Tax", Money(1), BillLineKind.TAX), "D Mart", DefaultSeed.TAXES))
        assertEquals(DefaultSeed.TAXES, after.lineCategory(BillLine("Tax", Money(1), BillLineKind.TAX), "Other", DefaultSeed.TAXES))
    }

    @Test fun `merging a duplicate keeps the items of either row`() = runBlocking {
        val recurring = app.hisaab.data.repository.RecurringRepository(db, clock)
        suspend fun merged(loggedLines: List<BillLine>, smsLines: List<BillLine>): List<BillLine> {
            val logged = add(loggedLines)
            val sms = (txns.add(expense(60_000).copy(source = app.hisaab.core.model.TxnSource.SMS, duplicateOfId = logged, lines = smsLines)) as InsertResult.Inserted).id
            val kept = recurring.mergeDuplicate(sms)!!
            return txns.get(kept)!!.lines.also { txns.delete(kept) }
        }
        assertEquals(lines, merged(lines, emptyList()))
        assertEquals(lines, merged(emptyList(), lines))
        assertEquals(lines, merged(lines, lines.take(1)))
    }

    @Test fun `items go into a backup, back out of it, and into the CSV`() = runBlocking {
        add()
        val prefs = UserPreferencesRepository(app.hisaab.testing.InMemoryDataStore())
        val manager = BackupManager(db, prefs, clock)
        val backup = manager.create()
        val file = BackupCodec.json.encodeToString(Backup.serializer(), backup).toByteArray()
        txns.delete(txns.observeAll().first().single().id)
        manager.restore(BackupCodec.decode(file, null))
        assertEquals(lines, txns.observeAll().first().single().lines)
        assertTrue(TransactionCsv.write(backup).contains("Rice 300.00; Mop 200.00 [Shopping]; Tax 25.00 [Taxes]"))

        val broken = backup.copy(transactions = backup.transactions.map { t -> t.copy(lines = t.lines.map { it.copy(categoryId = 9_999) }) })
        assertThrows(BackupException::class.java) { runBlocking { manager.restore(broken) } }
        // Version 3 files have no items.
        val v3 = String(file).replace(Regex(",\"lines\":\\[.*?]"), "").replace("\"version\":4", "\"version\":3")
        assertEquals(0, BackupCodec.decode(v3.toByteArray(), null).transactions.single().lines.size)
    }

    @Test fun `only expenses keep items`() {
        val form = app.hisaab.feature.transactions.editor.TransactionForm.from(expense(52_500).copy(lines = lines))
        assertEquals(Money(0), form.unexplained)
        assertEquals(lines, form.toTransaction(zone).lines)
        assertEquals(0, form.copy(type = TxnType.REFUND).toTransaction(zone).lines.size)
    }

    @Test fun `merging takes the bank's currency with its amount, and its merchant when there was none`() = runBlocking {
        val logged = (txns.add(expense(500_000).copy(merchant = null)) as InsertResult.Inserted).id
        val sms = (txns.add(expense(5_800).copy(source = app.hisaab.core.model.TxnSource.SMS, duplicateOfId = logged, currency = "USD", merchant = "Shop")) as InsertResult.Inserted).id
        val kept = txns.get(app.hisaab.data.repository.RecurringRepository(db, clock).mergeDuplicate(sms)!!)!!
        assertEquals(Triple(5_800L, "USD", "Shop"), Triple(kept.amount.minor, kept.currency, kept.merchant))
    }
}
