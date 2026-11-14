package app.hisaab.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import app.hisaab.core.model.InvalidTransactionException
import app.hisaab.core.model.TxnGroup
import app.hisaab.core.model.TxnValidationError
import app.hisaab.data.repository.RoomTransactionRepository
import app.hisaab.data.repository.RoomTxnGroupRepository
import app.hisaab.domain.repository.DuplicateNameException
import app.hisaab.domain.repository.InsertResult
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TxnGroupRepositoryTest : DbTest() {

    private lateinit var groups: RoomTxnGroupRepository
    private lateinit var txns: RoomTransactionRepository

    @Before fun setUp() {
        groups = RoomTxnGroupRepository(db, clock)
        txns = RoomTransactionRepository(db, clock)
    }

    private fun group(name: String) = TxnGroup(name = name, icon = "local_mall", color = "BLUE")

    @Test fun `add trims the name, orders groups and stamps creation time`() = runTest {
        val a = groups.add(group("  DMart 14 Nov "))
        val b = groups.add(group("HDFC card Nov"))
        val all = groups.observeAll().first()
        assertEquals(listOf(a, b), all.map { it.id })
        assertEquals("DMart 14 Nov", all[0].name)
        assertEquals(now, all[0].createdAt)
        assertTrue(all[1].sortOrder > all[0].sortOrder)
    }

    @Test fun `names are unique ignoring case`() = runTest {
        groups.add(group("DMart"))
        try {
            groups.add(group("dmart"))
            fail("Expected DuplicateNameException")
        } catch (_: DuplicateNameException) {
        }
        val other = groups.add(group("Trip"))
        try {
            groups.update(groups.get(other)!!.copy(name = "DMART"))
            fail("Expected DuplicateNameException")
        } catch (_: DuplicateNameException) {
        }
        // Renaming a group to its own name in another case is fine.
        groups.update(groups.get(other)!!.copy(name = "TRIP"))
        assertEquals("TRIP", groups.get(other)!!.name)
    }

    @Test fun `archived groups sort after active ones`() = runTest {
        val a = groups.add(group("Old"))
        val b = groups.add(group("New"))
        groups.setArchived(a, true)
        assertEquals(listOf(b, a), groups.observeAll().first().map { it.id })
    }

    @Test fun `deleting a group keeps its transactions, ungrouped`() = runTest {
        val g = groups.add(group("DMart"))
        val id = (txns.add(expense().copy(groupId = g)) as InsertResult.Inserted).id
        assertEquals(g, txns.get(id)!!.groupId)
        assertEquals(1, groups.transactionCount(g))

        groups.delete(g)

        assertNull(groups.get(g))
        assertNull(txns.get(id)!!.groupId)
    }

    @Test fun `a transaction can't point to a missing group`() = runTest {
        try {
            txns.add(expense().copy(groupId = 999))
            fail("Expected InvalidTransactionException")
        } catch (e: InvalidTransactionException) {
            assertEquals(listOf(TxnValidationError.GROUP_NOT_FOUND), e.errors)
        }
    }

    @Test fun `update keeps createdAt`() = runTest {
        val g = groups.add(group("DMart"))
        val created = groups.get(g)!!.createdAt
        groups.update(groups.get(g)!!.copy(icon = "folder", createdAt = java.time.Instant.EPOCH))
        assertEquals(created, groups.get(g)!!.createdAt)
        assertEquals("folder", groups.get(g)!!.icon)
    }
}
