package app.hisaab.feature.transactions.editor

import app.hisaab.core.model.Account
import app.hisaab.core.model.AccountType
import app.hisaab.core.model.Category
import app.hisaab.core.model.CategoryKind
import app.hisaab.core.ui.matching
import org.junit.Assert.assertEquals
import org.junit.Test

class EditorPickersTest {
    private fun cat(id: Long, parent: Long? = null) =
        Category(id = id, name = "C$id", kind = CategoryKind.EXPENSE, parentId = parent, icon = "x", color = "BLUE")

    private val categories = (1L..8L).map { cat(it) } + cat(20, parent = 2) + cat(21, parent = 2)

    @Test fun `account digits are shown once`() {
        fun label(name: String, mask: String?) = accountLabel(Account(name = name, type = AccountType.SAVINGS, maskLast4 = mask))
        assertEquals("ICICI Bank ••1002", label("ICICI Bank ••1002", "1002"))
        assertEquals("ICICI Bank ••1002", label("ICICI Bank", "1002"))
        assertEquals("Card 51002 ••1002", label("Card 51002", "1002"))
        assertEquals("Wallet", label("Wallet", null))
    }

    @Test fun `quick categories show the most used and always the selected one`() {
        assertEquals(listOf(20L, 5L, 1L, 2L, 3L, 4L), quickCategories(categories, listOf(20, 999, 5), null).map { it.id })
        assertEquals(listOf(8L, 20L, 5L, 1L, 2L, 3L), quickCategories(categories, listOf(20, 5), 8).map { it.id })
        assertEquals(listOf(20L, 5L, 1L, 2L, 3L, 4L), quickCategories(categories, listOf(20, 5), 5).map { it.id })
    }

    @Test fun `selecting a subcategory drops no chip when there is room`() {
        val few = listOf(cat(1), cat(2), cat(3), cat(9, parent = 1))
        assertEquals(listOf(9L, 1L, 2L, 3L), quickCategories(few, emptyList(), 9).map { it.id })
    }

    @Test fun `sheet groups subcategories under their parent and search narrows them`() {
        val sections = categorySections(categories)
        assertEquals(listOf("C2", "More categories"), sections.map { it.title })
        assertEquals(listOf(2L, 20L, 21L), sections[0].items.map { it.id })
        assertEquals(listOf(21L), sections.matching("c21").flatMap { it.items }.map { it.id })
        assertEquals("a parent match keeps its subcategories", listOf(2L, 20L, 21L), sections.matching("c2").flatMap { it.items }.map { it.id })
        assertEquals("the catch-all heading isn't searchable", 0, sections.matching("more").size)
        assertEquals(10, sections.sumOf { it.items.size })
        assertEquals(1, categorySections(listOf(cat(30, parent = 9))).single().items.size)
    }
}
