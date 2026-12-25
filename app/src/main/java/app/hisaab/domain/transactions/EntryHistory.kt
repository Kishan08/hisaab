package app.hisaab.domain.transactions

import app.hisaab.core.model.BillLine
import app.hisaab.core.model.BillLineKind
import app.hisaab.core.model.PaymentMethod
import app.hisaab.core.model.TxnType

/** What the entry screen learns from one confirmed transaction. */
data class PastEntry(
    val type: TxnType,
    val merchant: String?,
    val categoryId: Long?,
    val parentCategoryId: Long?,
    val payment: Payment,
    /**
     * False when [payment] shouldn't be learned: the SMS didn't say how it was paid, the account is archived, or
     * the row was logged by a recurring rule, whose method is only assumed from its account.
     */
    val paymentKnown: Boolean,
)

/** How something was paid. Learned as a pair, so the account always fits the method. */
data class Payment(val method: PaymentMethod, val accountId: Long?)

/** One line of a past bill. A null [categoryId] means it was left in the bill's own category. */
data class PastLine(val merchant: String?, val kind: BillLineKind, val name: String, val categoryId: Long?)

/** Defaults and suggestions learned from past [entries] and bill [lines], which are ordered newest first. */
class EntryHistory(private val entries: List<PastEntry> = emptyList(), private val lines: List<PastLine> = emptyList()) {

    /** Past names containing [query], most used first, then most recent. A name already typed in full isn't offered. */
    fun merchants(type: TxnType, query: String, limit: Int = MERCHANT_LIMIT): List<String> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        return entries.asSequence()
            .filter { it.type == type }
            .mapNotNull { it.merchant?.trim() }
            .filter { it.contains(q, ignoreCase = true) && !it.equals(q, ignoreCase = true) }
            .groupBy { it.lowercase() }
            .values
            .sortedByDescending { it.size } // Stable, so equal counts stay newest first.
            .take(limit)
            .map { it.first() }
    }

    /** The category last used for [merchant]. */
    fun categoryFor(type: TxnType, merchant: String): Long? =
        entries.firstOrNull { it.type == type && it.isFrom(merchant) && it.categoryId != null }?.categoryId

    /**
     * The category of a bill line: what the user last chose for it at [merchant], or else at any other shop. Null
     * means the bill's own category. Tax starts in [taxes] and is learned like an item.
     */
    fun lineCategory(line: BillLine, merchant: String, taxes: Long?): Long? {
        val same = lines.filter { it.kind == line.kind && key(it.name) == key(line.name) }
        same.firstOrNull { merchant.isNotBlank() && it.merchant?.trim().equals(merchant.trim(), ignoreCase = true) }?.let { return it.categoryId }
        // Being left in another shop's category says nothing about this shop.
        return same.firstOrNull { it.categoryId != null }?.categoryId ?: taxes.takeIf { line.kind == BillLineKind.TAX }
    }

    /** Spacing and punctuation vary between scans of the same item. */
    private fun key(name: String) = name.lowercase().filter(Char::isLetterOrDigit)

    /** Categories by how often they're used, then most recent. */
    fun frequentCategories(type: TxnType): List<Long> =
        entries.filter { it.type == type }.mapNotNull { it.categoryId }.byFrequency()

    /**
     * The usual way of paying, from the closest history there is: this merchant, this category, its parent with
     * the other subcategories, then everything of this [type]. [accepts] keeps only payments that fit what the
     * user already chose. Null when nothing fits.
     */
    fun payment(
        type: TxnType,
        merchant: String,
        categoryId: Long?,
        parentCategoryId: Long?,
        accepts: (Payment) -> Boolean = { true },
    ): Payment? {
        val usable = entries.filter { it.type == type && it.paymentKnown && accepts(it.payment) }
        val family = parentCategoryId ?: categoryId
        val levels = listOf<(PastEntry) -> Boolean>(
            { it.isFrom(merchant) },
            { categoryId != null && it.categoryId == categoryId },
            { family != null && (it.categoryId == family || it.parentCategoryId == family) },
            { true },
        )
        return levels.firstNotNullOfOrNull { level ->
            usable.filter(level).take(RECENT).map { it.payment }.byFrequency().firstOrNull()
        }
    }

    private fun PastEntry.isFrom(name: String) =
        name.isNotBlank() && this.merchant?.trim().equals(name.trim(), ignoreCase = true)

    /** Distinct values, most frequent first. The sort is stable, so ties go to the one used latest. */
    private fun <T> List<T>.byFrequency(): List<T> =
        groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.map { it.key }

    private companion object {
        const val MERCHANT_LIMIT = 5
        /** Only recent entries decide the payment, so a changed habit is picked up. */
        const val RECENT = 20
    }
}
