package app.hisaab.domain.merchant

import app.hisaab.core.model.MatchType
import app.hisaab.core.model.MerchantRule
import app.hisaab.core.model.RuleOrigin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MerchantRuleMatcherTest {

    private fun rule(pattern: String, type: MatchType = MatchType.CONTAINS, cat: Long = 1, origin: RuleOrigin = RuleOrigin.BUILT_IN, priority: Int = 0) =
        MerchantRule(id = pattern.hashCode().toLong(), pattern = pattern, matchType = type, categoryId = cat, origin = origin, priority = priority)

    @Test fun `normalizes punctuation and case`() {
        assertEquals("swiggy order 123", MerchantNormalizer.normalize("  SWIGGY*Order-123 "))
        assertEquals("", MerchantNormalizer.normalize("***"))
    }

    @Test fun `contains matches whole words only`() {
        val ola = rule("ola")
        assertEquals(ola, MerchantRuleMatcher.bestMatch("OLA Cabs", listOf(ola)))
        assertEquals(ola, MerchantRuleMatcher.bestMatch("upi ola", listOf(ola)))
        assertNull(MerchantRuleMatcher.bestMatch("Coca Cola", listOf(ola)))
        assertNull(MerchantRuleMatcher.bestMatch("Olaplex", listOf(ola)))
    }

    @Test fun `multi-word patterns`() {
        val r = rule("indian oil")
        assertEquals(r, MerchantRuleMatcher.bestMatch("INDIAN OIL CORP LTD", listOf(r)))
        assertNull(MerchantRuleMatcher.bestMatch("indianoil", listOf(r)))
    }

    @Test fun `prefix and exact`() {
        val p = rule("amazon", MatchType.PREFIX)
        val e = rule("amazon pay", MatchType.EXACT, cat = 2)
        assertEquals(p, MerchantRuleMatcher.bestMatch("amazon in", listOf(p)))
        assertNull(MerchantRuleMatcher.bestMatch("pay amazon", listOf(p)))
        assertEquals(e, MerchantRuleMatcher.bestMatch("Amazon Pay", listOf(p, e)))
    }

    @Test fun `user beats learned beats built-in`() {
        val builtIn = rule("swiggy", cat = 1)
        val learned = rule("swiggy", MatchType.EXACT, cat = 2, origin = RuleOrigin.LEARNED)
        val user = rule("swiggy", MatchType.REGEX, cat = 3, origin = RuleOrigin.USER)
        assertEquals(3L, MerchantRuleMatcher.bestMatch("swiggy", listOf(builtIn, learned, user))?.categoryId)
        assertEquals(2L, MerchantRuleMatcher.bestMatch("swiggy", listOf(builtIn, learned))?.categoryId)
    }

    @Test fun `longer pattern wins on a tie`() {
        val short = rule("amazon", cat = 1)
        val long = rule("amazon prime", cat = 2)
        assertEquals(2L, MerchantRuleMatcher.bestMatch("amazon prime video", listOf(short, long))?.categoryId)
    }

    @Test fun `bad regex never matches and never throws`() {
        assertNull(MerchantRuleMatcher.bestMatch("anything", listOf(rule("([", MatchType.REGEX))))
    }

    @Test fun `learned rule is exact and normalised`() {
        val r = MerchantRuleMatcher.learnedRuleFor(" Chai Point! ", 7)!!
        assertEquals("chai point", r.pattern)
        assertEquals(MatchType.EXACT, r.matchType)
        assertEquals(RuleOrigin.LEARNED, r.origin)
        assertNull(MerchantRuleMatcher.learnedRuleFor("---", 7))
    }

    @Test fun `channel names are placeholders`() {
        listOf("UPI Payment", "upi", "NEFT Transfer", "IMPS", "ATM Andheri West", "Cash withdrawal", "9876543210",
            "Card payment", "Transfer to self", "", "  ", "UPI/P2P/1234", "NACH debit").forEach {
            assertTrue("'$it' should be a placeholder", MerchantRuleMatcher.isPlaceholder(it))
        }
    }

    @Test fun `real names are not placeholders`() {
        listOf("Swiggy", "Ramesh Kumar", "Amazon card", "Bank of Baroda", "Paytm", "Sharma Kirana", "Cafe 24x7").forEach {
            assertFalse("'$it' should not be a placeholder", MerchantRuleMatcher.isPlaceholder(it))
        }
    }

    @Test fun `nothing is learned from a placeholder`() {
        assertNull(MerchantRuleMatcher.learnedRuleFor("UPI payment", 1))
        assertEquals("ramesh kumar", MerchantRuleMatcher.learnedRuleFor("Ramesh Kumar", 1)!!.pattern)
    }
}
