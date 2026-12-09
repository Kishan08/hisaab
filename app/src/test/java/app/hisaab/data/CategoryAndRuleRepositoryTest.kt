package app.hisaab.data

import android.database.sqlite.SQLiteConstraintException
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.hisaab.core.model.Category
import app.hisaab.core.model.CategoryKind
import app.hisaab.core.model.MatchType
import app.hisaab.core.model.RuleOrigin
import app.hisaab.core.model.TxnType
import app.hisaab.data.database.DefaultSeed
import app.hisaab.data.database.hisaabMigrations
import app.hisaab.data.repository.RoomCategoryRepository
import app.hisaab.data.repository.RoomMerchantRuleRepository
import app.hisaab.data.repository.RoomTransactionRepository
import app.hisaab.domain.merchant.MerchantNormalizer
import app.hisaab.domain.repository.DuplicateNameException
import app.hisaab.domain.repository.InUseException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CategoryAndRuleRepositoryTest : DbTest() {

    private lateinit var categories: RoomCategoryRepository
    private lateinit var rules: RoomMerchantRuleRepository
    private lateinit var txns: RoomTransactionRepository

    @Before fun setUp() {
        categories = RoomCategoryRepository(db, clock)
        rules = RoomMerchantRuleRepository(db, clock)
        txns = RoomTransactionRepository(db, clock)
    }

    private var nextAmount = 10_000L

    /** Adds a manual transaction with a distinct amount and returns its id. */
    private suspend fun addTxn(t: app.hisaab.core.model.Transaction): Long =
        (txns.add(t.copy(amount = app.hisaab.core.model.Money(nextAmount++))) as app.hisaab.domain.repository.InsertResult.Inserted).id

    private fun cat(name: String, kind: CategoryKind = CategoryKind.EXPENSE, parent: Long? = null) =
        Category(name = name, kind = kind, parentId = parent, icon = "category", color = "SLATE")

    // --- seed ---

    @Test fun `default categories and rules are seeded once`() = runTest {
        assertEquals(DefaultSeed.categories.size, db.categoryDao().count())
        assertEquals(DefaultSeed.rules.size, db.merchantRuleDao().count())
        val expense = categories.observe(CategoryKind.EXPENSE).first()
        assertEquals("Food & dining", expense.first().name)
        assertTrue(expense.all { it.isDefault })
        assertTrue(categories.observe(CategoryKind.INCOME).first().any { it.name == "Salary" })
    }

    @Test fun `seed data is internally consistent`() {
        val ids = DefaultSeed.categories.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        val patterns = DefaultSeed.rules.map { it.pattern to it.matchType }
        assertEquals("duplicate seed rule", patterns.size, patterns.toSet().size)
        DefaultSeed.rules.forEach {
            assertTrue("${it.pattern} -> unknown category", it.categoryId in ids)
            assertEquals("${it.pattern} is not normalised", MerchantNormalizer.normalize(it.pattern), it.pattern)
            val kind = DefaultSeed.categories.first { c -> c.id == it.categoryId }.kind
            assertEquals(CategoryKind.EXPENSE, kind)
        }
    }

    // --- categories ---

    @Test fun `names are unique per kind and parent, ignoring case`() = runTest {
        expectDuplicate { categories.add(cat("groceries")) }
        // Same name is fine for the other kind.
        categories.add(cat("Groceries", CategoryKind.INCOME))
        val id = categories.add(cat("Plants"))
        expectDuplicate { categories.update(categories.get(id)!!.copy(name = "RENT")) }
    }

    @Test fun `new categories go to the end and are not defaults`() = runTest {
        val id = categories.add(cat("  Plants  "))
        val pets = categories.get(id)!!
        assertEquals("Plants", pets.name)
        assertFalse(pets.isDefault)
        assertEquals("Plants", categories.observe(CategoryKind.EXPENSE).first().last().name)
    }

    @Test fun `subcategories are one level deep and share the parent's kind`() = runTest {
        val sub = categories.add(cat("Cafes", parent = DefaultSeed.FOOD))
        // Same name under a different parent is allowed.
        categories.add(cat("Cafes", parent = DefaultSeed.TRAVEL))
        expectIllegal { categories.add(cat("Espresso", parent = sub)) }
        expectIllegal { categories.add(cat("Bonus", CategoryKind.INCOME, parent = DefaultSeed.FOOD)) }
    }

    @Test fun `archived categories are hidden unless asked for`() = runTest {
        categories.setArchived(DefaultSeed.EDUCATION, true)
        assertFalse(categories.observe(CategoryKind.EXPENSE).first().any { it.id == DefaultSeed.EDUCATION })
        assertTrue(categories.observe(CategoryKind.EXPENSE, includeArchived = true).first().any { it.id == DefaultSeed.EDUCATION })
    }

    @Test fun `reassign and delete moves transactions and rules`() = runTest {
        val txnId = (txns.add(expense(categoryId = DefaultSeed.ENTERTAINMENT)) as app.hisaab.domain.repository.InsertResult.Inserted).id
        categories.reassignAndDelete(DefaultSeed.ENTERTAINMENT, DefaultSeed.SUBSCRIPTIONS)
        assertNull(categories.get(DefaultSeed.ENTERTAINMENT))
        assertEquals(DefaultSeed.SUBSCRIPTIONS, txns.get(txnId)!!.categoryId)
        assertEquals(DefaultSeed.SUBSCRIPTIONS, rules.categorize("BookMyShow")!!.categoryId)
    }

    @Test fun `a used category can't be deleted directly`() = runTest {
        txns.add(expense(categoryId = DefaultSeed.FOOD))
        try {
            db.categoryDao().delete(DefaultSeed.FOOD)
            fail("Expected foreign key RESTRICT")
        } catch (_: SQLiteConstraintException) {
        }
    }

    @Test fun `parent with subcategories can't be deleted`() = runTest {
        categories.add(cat("Cafes", parent = DefaultSeed.FOOD))
        try {
            categories.reassignAndDelete(DefaultSeed.FOOD, DefaultSeed.OTHER_EXPENSE)
            fail("Expected InUseException")
        } catch (_: InUseException) {
        }
    }

    @Test fun `replacement must be another category of the same kind`() = runTest {
        expectIllegal { categories.reassignAndDelete(DefaultSeed.FOOD, DefaultSeed.SALARY) }
        expectIllegal { categories.reassignAndDelete(DefaultSeed.FOOD, DefaultSeed.FOOD) }
    }

    // --- merchant rules ---

    @Test fun `built-in rules categorise common merchants`() = runTest {
        assertEquals(DefaultSeed.FOOD, rules.categorize("SWIGGY*ORDER 8812")!!.categoryId)
        assertEquals(DefaultSeed.TRANSPORT, rules.categorize("Uber India")!!.categoryId)
        assertEquals(DefaultSeed.FUEL, rules.categorize("INDIAN OIL PETROL PUMP")!!.categoryId)
        assertNull(rules.categorize("Ramesh Kumar"))
    }

    @Test fun `shop-type words catch local businesses`() = runTest {
        assertEquals(DefaultSeed.GROCERIES, rules.categorize("Ramesh Kirana")!!.categoryId)
        assertEquals(DefaultSeed.FOOD, rules.categorize("Shree Sweets & Bakers")!!.categoryId)
        assertEquals(DefaultSeed.HEALTH, rules.categorize("New Life Medicals")!!.categoryId)
        assertEquals(DefaultSeed.PERSONAL_CARE, rules.categorize("Style Unisex Salon")!!.categoryId)
    }

    @Test fun `brands beat shop words, and longer phrases beat shorter ones`() = runTest {
        assertEquals(DefaultSeed.FOOD, rules.categorize("Starbucks Mart")!!.categoryId) // brand over "mart"
        assertEquals(DefaultSeed.TRAVEL, rules.categorize("City Car Rental")!!.categoryId) // "car rental" over "rental"
        assertEquals(DefaultSeed.SHOPPING, rules.categorize("Ola Electric")!!.categoryId) // over "ola"
        assertEquals(DefaultSeed.FOOD, rules.categorize("PAYTM*KFC")!!.categoryId) // a wallet name doesn't hide the shop
        assertEquals(DefaultSeed.OTHER_EXPENSE, rules.categorize("Amazon Pay India")!!.categoryId)
        assertEquals(DefaultSeed.SHOPPING, rules.categorize("Amazon Seller Services")!!.categoryId)
    }

    @Test fun `categorising records a hit`() = runTest {
        val rule = rules.categorize("Zomato")!!
        rules.categorize("zomato ltd")
        assertEquals(2, db.merchantRuleDao().getAll().first { it.id == rule.id }.hitCount)
    }

    @Test fun `learning a correction beats the built-in rule`() = runTest {
        rules.learn("Swiggy", DefaultSeed.GROCERIES) // e.g. Instamart orders billed as "Swiggy"
        val r = rules.categorize("SWIGGY")!!
        assertEquals(DefaultSeed.GROCERIES, r.categoryId)
        assertEquals(RuleOrigin.LEARNED, r.origin)
        // Other merchants keep the built-in rule.
        assertEquals(DefaultSeed.FOOD, rules.categorize("Swiggy Dineout")!!.categoryId)
        // Learning again updates rather than duplicating.
        rules.learn("swiggy", DefaultSeed.FOOD)
        assertEquals(1, db.merchantRuleDao().getAll().count { it.pattern == "swiggy" && it.matchType == MatchType.EXACT })
        assertEquals(DefaultSeed.FOOD, rules.categorize("Swiggy")!!.categoryId)
    }

    @Test fun `nothing is learned from a channel name or a pick of Other`() = runTest {
        val before = db.merchantRuleDao().count()
        assertNull(rules.learn("UPI Payment", DefaultSeed.FOOD))
        assertNull(rules.learn("ATM MG Road", DefaultSeed.FOOD))
        assertNull(rules.learn("Swiggy", DefaultSeed.OTHER_EXPENSE))
        assertEquals(before, db.merchantRuleDao().count())
    }

    @Test fun `learning moves earlier uncategorised transactions of the same kind`() = runTest {
        val inOther = addTxn(expense(categoryId = DefaultSeed.OTHER_EXPENSE).copy(merchant = "SWIGGY"))
        val inFood = addTxn(expense(categoryId = DefaultSeed.FOOD))
        val otherMerchant = addTxn(expense(categoryId = DefaultSeed.OTHER_EXPENSE).copy(merchant = "Zomato"))
        val income = addTxn(expense(categoryId = DefaultSeed.OTHER_INCOME, type = TxnType.INCOME))

        val learned = rules.learn("Swiggy", DefaultSeed.GROCERIES)!!
        assertEquals(setOf(inOther), learned.moved.keys)
        assertTrue(learned.ruleChanged)
        assertEquals(DefaultSeed.GROCERIES, txns.get(inOther)!!.categoryId)
        assertEquals(DefaultSeed.FOOD, txns.get(inFood)!!.categoryId) // filed by the user: left alone
        assertEquals(DefaultSeed.OTHER_EXPENSE, txns.get(otherMerchant)!!.categoryId)
        assertEquals(DefaultSeed.OTHER_INCOME, txns.get(income)!!.categoryId) // money in isn't a grocery
    }

    @Test fun `undo restores the rule and the moved transactions`() = runTest {
        val moved = addTxn(expense(categoryId = DefaultSeed.OTHER_EXPENSE))
        val learned = rules.learn("Swiggy", DefaultSeed.GROCERIES)!!

        assertTrue(rules.undoLearn(learned))
        assertEquals(DefaultSeed.OTHER_EXPENSE, txns.get(moved)!!.categoryId)
        assertEquals(DefaultSeed.FOOD, rules.categorize("Swiggy")!!.categoryId) // back to the built-in rule
        assertTrue(db.merchantRuleDao().getAll().none { it.origin == RuleOrigin.LEARNED })
    }

    @Test fun `undo restores a previously learned rule and keeps later edits`() = runTest {
        rules.learn("Swiggy", DefaultSeed.GROCERIES)
        val a = addTxn(expense(categoryId = DefaultSeed.OTHER_EXPENSE))
        val b = addTxn(expense(categoryId = DefaultSeed.OTHER_EXPENSE))
        val learned = rules.learn("Swiggy", DefaultSeed.ENTERTAINMENT)!!
        txns.update(txns.get(b)!!.copy(categoryId = DefaultSeed.TRAVEL)) // changed again by hand

        assertTrue(rules.undoLearn(learned))
        assertEquals(DefaultSeed.GROCERIES, rules.categorize("Swiggy")!!.categoryId)
        assertEquals(DefaultSeed.OTHER_EXPENSE, txns.get(a)!!.categoryId)
        assertEquals(DefaultSeed.TRAVEL, txns.get(b)!!.categoryId)
    }

    @Test fun `undo does nothing once the merchant was re-learned`() = runTest {
        val first = rules.learn("Swiggy", DefaultSeed.GROCERIES)!!
        rules.learn("Swiggy", DefaultSeed.ENTERTAINMENT)
        assertFalse(rules.undoLearn(first))
        assertEquals(DefaultSeed.ENTERTAINMENT, rules.categorize("Swiggy")!!.categoryId)
    }

    @Test fun `re-picking the same category still moves stragglers but changes no rule`() = runTest {
        rules.learn("Swiggy", DefaultSeed.GROCERIES)
        val late = addTxn(expense(categoryId = DefaultSeed.OTHER_EXPENSE))
        val again = rules.learn("swiggy", DefaultSeed.GROCERIES)!!
        assertFalse(again.ruleChanged)
        assertEquals(setOf(late), again.moved.keys)
    }

    private fun userRule(pattern: String, category: Long, type: MatchType = MatchType.CONTAINS, shownAs: String? = null) =
        app.hisaab.core.model.MerchantRule(pattern = pattern, matchType = type, categoryId = category, displayName = shownAs, origin = RuleOrigin.USER)

    @Test fun `a saved rule renames and files the existing transactions it decides`() = runTest {
        val inOther = addTxn(expense(categoryId = DefaultSeed.OTHER_EXPENSE).copy(merchant = "AMZN MKTP IN"))
        val filed = addTxn(expense(categoryId = DefaultSeed.GIFTS_DONATIONS).copy(merchant = "AMZN MKTP IN 2"))
        val unrelated = addTxn(expense(categoryId = DefaultSeed.OTHER_EXPENSE).copy(merchant = "Zomato"))

        val applied = rules.save(userRule("amzn mktp", DefaultSeed.SHOPPING, shownAs = "Amazon"))

        assertEquals(2, applied.renamed)
        assertEquals(1, applied.recategorised)
        assertEquals("Amazon", txns.get(inOther)!!.merchant)
        assertEquals(DefaultSeed.SHOPPING, txns.get(inOther)!!.categoryId)
        assertEquals(DefaultSeed.GIFTS_DONATIONS, txns.get(filed)!!.categoryId) // filed by the user: category stays
        assertEquals("Zomato", txns.get(unrelated)!!.merchant)
    }

    @Test fun `editing a built-in rule makes it the user's`() = runTest {
        val builtIn = db.merchantRuleDao().getAll().first { it.pattern == "swiggy" }
        rules.save(userRule("swiggy", DefaultSeed.GROCERIES).copy(id = builtIn.id))
        val r = rules.get(builtIn.id)!!
        assertEquals(RuleOrigin.USER, r.origin)
        assertEquals(DefaultSeed.GROCERIES, rules.categorize("Swiggy")!!.categoryId)
    }

    @Test fun `rules can't repeat a pattern, and regexes must be valid`() = runTest {
        rules.save(userRule("Chai Wala", DefaultSeed.FOOD))
        expectDuplicate { rules.save(userRule("chai  wala!", DefaultSeed.FOOD)) }
        try { rules.save(userRule("([", DefaultSeed.FOOD, MatchType.REGEX)); fail("bad regex saved") } catch (_: IllegalArgumentException) {}
        try { rules.save(userRule("  ", DefaultSeed.FOOD)); fail("empty pattern saved") } catch (_: IllegalArgumentException) {}
    }

    @Test fun `changing the category of a renamed merchant updates the rule that renamed it`() = runTest {
        rules.save(userRule("amzn mktp", DefaultSeed.SHOPPING, shownAs = "Amazon"))
        val learned = rules.learn("Amazon", DefaultSeed.GROCERIES)!!
        assertEquals(DefaultSeed.GROCERIES, rules.categorize("AMZN MKTP IN")!!.categoryId) // the raw name of future SMS
        assertTrue(db.merchantRuleDao().getAll().none { it.origin == RuleOrigin.LEARNED && it.pattern == "amazon" })

        assertTrue(rules.undoLearn(learned))
        assertEquals(DefaultSeed.SHOPPING, rules.categorize("AMZN MKTP IN")!!.categoryId)
        assertEquals(RuleOrigin.USER, db.merchantRuleDao().getAll().first { it.pattern == "amzn mktp" }.origin)
    }

    @Test fun `deleting a rule leaves filed transactions alone`() = runTest {
        val applied = rules.save(userRule("chai wala", DefaultSeed.FOOD))
        val t = addTxn(expense(categoryId = DefaultSeed.FOOD).copy(merchant = "Chai Wala"))
        rules.delete(applied.ruleId)
        assertNull(rules.get(applied.ruleId))
        assertEquals(DefaultSeed.FOOD, txns.get(t)!!.categoryId)
    }

    @Test fun `upgrade migration adds new built-in rules and keeps learned ones`() = runTest {
        val sql = db.openHelper.writableDatabase
        sql.execSQL("DELETE FROM merchant_rules WHERE origin = 'BUILT_IN' AND priority < 0")
        sql.execSQL("UPDATE merchant_rules SET origin = 'LEARNED', category_id = ${DefaultSeed.RENT} WHERE pattern = 'swiggy'")

        hisaabMigrations(clock).first().migrate(sql)

        // The v1→2 migration brings back the shop words of its time; v5 shop words come with the v5 migration.
        assertEquals(DefaultSeed.rules.size - DefaultSeed.rulesV5.count { it.priority < 0 }, db.merchantRuleDao().count())
        val swiggy = db.merchantRuleDao().getAll().single { it.pattern == "swiggy" }
        assertEquals(RuleOrigin.LEARNED, swiggy.origin)
        assertEquals(DefaultSeed.RENT, swiggy.categoryId)
        assertEquals(DefaultSeed.GROCERIES, rules.categorize("Ramesh Kirana")!!.categoryId)
    }

    @Test fun `unused category can be deleted, used one can't`() = runTest {
        txns.add(expense(categoryId = DefaultSeed.FOOD))
        assertEquals(1, categories.transactionCount(DefaultSeed.FOOD))
        try {
            categories.delete(DefaultSeed.FOOD); fail("Expected InUseException")
        } catch (_: InUseException) {
        }
        // Fuel is unused; its built-in merchant rules go with it.
        val fuelRules = db.merchantRuleDao().getAll().count { it.categoryId == DefaultSeed.FUEL }
        assertTrue(fuelRules > 0)
        categories.delete(DefaultSeed.FUEL)
        assertNull(categories.get(DefaultSeed.FUEL))
        assertEquals(0, db.merchantRuleDao().getAll().count { it.categoryId == DefaultSeed.FUEL })
    }

    @Test fun `parent with subcategories can't be deleted directly`() = runTest {
        categories.add(cat("Cafes", parent = DefaultSeed.FOOD))
        try {
            categories.delete(DefaultSeed.FOOD); fail("Expected InUseException")
        } catch (_: InUseException) {
        }
    }

    @Test fun `suggest does not record a hit`() = runTest {
        val rule = rules.suggest("Zomato")!!
        assertEquals(DefaultSeed.FOOD, rule.categoryId)
        assertEquals(0, db.merchantRuleDao().getAll().first { it.id == rule.id }.hitCount)
    }

    private suspend fun expectDuplicate(block: suspend () -> Unit) {
        try {
            block(); fail("Expected DuplicateNameException")
        } catch (_: DuplicateNameException) {
        }
    }

    private suspend fun expectIllegal(block: suspend () -> Unit) {
        try {
            block(); fail("Expected IllegalArgumentException")
        } catch (_: IllegalArgumentException) {
        }
    }
}
