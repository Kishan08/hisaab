package app.hisaab.domain.merchant

import app.hisaab.core.model.MatchType
import app.hisaab.core.model.MerchantRule
import app.hisaab.core.model.RuleOrigin

object MerchantNormalizer {
    private val NON_ALNUM = Regex("[^a-z0-9]+")

    /** "SWIGGY*Order 123" -> "swiggy order 123". Used for both rule patterns and merchants. */
    fun normalize(raw: String): String = raw.lowercase().replace(NON_ALNUM, " ").trim()
}

/**
 * Picks the best category rule for a merchant. Ranking: origin (USER > LEARNED > BUILT_IN), then priority,
 * then match specificity (EXACT > PREFIX > CONTAINS > REGEX), then the longer pattern.
 * CONTAINS and PREFIX match whole words only, so "ola" does not match "coca cola".
 */
object MerchantRuleMatcher {

    fun bestMatch(merchant: String, rules: List<MerchantRule>): MerchantRule? {
        val m = MerchantNormalizer.normalize(merchant)
        if (m.isEmpty()) return null
        return rules
            .filter { matches(m, it) }
            .minWithOrNull(
                compareBy<MerchantRule> { it.origin.ordinal }
                    .thenByDescending { it.priority }
                    .thenBy { it.matchType.ordinal }
                    .thenByDescending { it.pattern.length },
            )
    }

    fun matches(normalizedMerchant: String, rule: MerchantRule): Boolean {
        val p = rule.pattern
        if (p.isEmpty()) return false
        return when (rule.matchType) {
            MatchType.EXACT -> normalizedMerchant == p
            MatchType.PREFIX -> normalizedMerchant == p || normalizedMerchant.startsWith("$p ")
            MatchType.CONTAINS -> " $normalizedMerchant ".contains(" $p ")
            MatchType.REGEX -> runCatching { Regex(p).containsMatchIn(normalizedMerchant) }.getOrDefault(false)
        }
    }

    /**
     * Rule created when the user re-categorises a merchant; it then outranks built-in rules.
     * Null for names that describe how money moved rather than who got it (see [isPlaceholder]).
     */
    fun learnedRuleFor(merchant: String, categoryId: Long): MerchantRule? {
        val p = MerchantNormalizer.normalize(merchant)
        if (isPlaceholder(p)) return null
        return MerchantRule(
            pattern = p,
            matchType = MatchType.EXACT,
            categoryId = categoryId,
            displayName = merchant.trim(),
            origin = RuleOrigin.LEARNED,
        )
    }

    /**
     * True when a merchant name only describes the payment channel ("UPI payment", "NEFT transfer",
     * "ATM Andheri West", a bare phone number). Learning from such a name would file every payment
     * of that kind under one category, so only the edited transaction changes.
     */
    fun isPlaceholder(merchant: String): Boolean {
        val words = MerchantNormalizer.normalize(merchant).split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty() || words.none { w -> w.any(Char::isLetter) }) return true
        if ("atm" in words) return true
        return words.all { it in CHANNEL_WORDS || it.all(Char::isDigit) }
    }

    private val CHANNEL_WORDS = setOf(
        "upi", "neft", "imps", "rtgs", "nach", "ach", "ecs", "mandate", "autopay",
        "cash", "withdrawal", "deposit", "transfer", "transferred", "fund", "funds",
        "payment", "payments", "paid", "pay", "txn", "transaction", "debit", "debited", "credit", "credited",
        "card", "pos", "bank", "account", "ac", "acct", "a", "c", "self", "own", "online", "mobile", "net",
        "banking", "netbanking", "wallet", "by", "to", "from", "via", "for", "of", "the", "at", "info",
        "unknown", "merchant", "other", "others", "na", "p2p", "p2a", "p2m",
    )
}
