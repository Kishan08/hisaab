package app.hisaab.domain.transactions

import app.hisaab.core.model.BillLine
import app.hisaab.core.model.Money
import app.hisaab.core.model.Transaction
import app.hisaab.core.model.TxnStatus
import app.hisaab.core.model.TxnType
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/** What is already recorded for a scanned payment: usually one entry, or several when each item was entered on its own. */
data class Recorded(val entries: List<Transaction>, val groupName: String? = null) {
    val single: Transaction? get() = entries.singleOrNull()

    /** The group all the entries are in, if there is one. */
    val groupId: Long? get() = entries.map { it.groupId }.distinct().singleOrNull()
}

/** A payment read from a receipt, compared with what is already recorded. */
data class ScannedPayment(
    val type: TxnType,
    val amount: Money?,
    val currency: String,
    val date: LocalDate,
    val merchant: String,
    val upiRef: String?,
    val lines: List<BillLine> = emptyList(),
) {
    /**
     * What in [recorded] looks like this payment. One entry that matches comes first, best match first: the same UPI reference, the same amount that
     * day, or the same amount at the same shop within [NEARBY_DAYS] (an entry typed later often keeps the day it was typed).
     * Entries typed by hand often drop the paise, so amounts less than one rupee apart are the same.
     * Otherwise, entries that day which are this bill entered item by item.
     */
    fun findIn(recorded: List<Transaction>): Recorded? {
        val candidates = recorded.filter { it.type == type && it.status != TxnStatus.IGNORED }
        return (oneEntry(candidates)?.let(::listOf) ?: itemByItem(candidates.filter { it.currency == currency && it.daysAway() == 0L }))
            ?.let { Recorded(it) }
    }

    /** A group that adds up to the bill that day, or else entries with the amounts of items that make up at least half of it. */
    private fun itemByItem(sameDay: List<Transaction>): List<Transaction>? {
        val paid = amount?.minor ?: return null
        sameDay.filter { it.groupId != null }.groupBy { it.groupId }.values
            .firstOrNull { group -> group.size > 1 && abs(group.sumOf { it.amount.minor } - paid) < ONE_RUPEE }
            ?.let { return it }
        val left = sameDay.toMutableList()
        val matched = lines.mapNotNull { line -> left.firstOrNull { it.amount == line.amount }?.also(left::remove) }
        return matched.takeIf { it.size > 1 && it.sumOf { t -> t.amount.minor } * 2 >= paid }
    }

    private fun oneEntry(candidates: List<Transaction>): Transaction? {
        candidates.firstOrNull { upiRef != null && it.upiRef == upiRef }?.let { return it }
        val paid = amount ?: return null
        return candidates
            .filter { it.currency == currency && abs(it.amount.minor - paid.minor) < ONE_RUPEE }
            .filter { it.daysAway() == 0L || (it.daysAway() <= NEARBY_DAYS && sameShop(it.merchant.orEmpty(), merchant)) }
            .minWithOrNull(compareBy({ it.daysAway() }, { !sameShop(it.merchant.orEmpty(), merchant) }, { abs(it.amount.minor - paid.minor) }))
    }

    private fun Transaction.daysAway(): Long = abs(ChronoUnit.DAYS.between(occurredAt.atZone(zoneId).toLocalDate(), date))

    companion object {
        const val NEARBY_DAYS = 3L
        private const val ONE_RUPEE = 100L

        /** Names typed by hand are spelled differently, so one distinctive word in common is enough. */
        private fun sameShop(a: String, b: String): Boolean = words(a).any { it in words(b) }

        private fun words(name: String): Set<String> =
            name.lowercase().split(Regex("[^\\p{L}\\p{M}\\p{N}]+")).filter { it.length >= 4 && it !in COMMON }.toSet()

        private val COMMON = setOf("store", "stores", "shop", "traders", "restaurant", "hotel", "mart", "enterprise", "enterprises", "private", "limited", "india")
    }
}
