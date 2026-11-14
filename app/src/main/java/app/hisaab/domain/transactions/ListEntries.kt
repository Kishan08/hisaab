package app.hisaab.domain.transactions

import app.hisaab.core.model.Transaction

/** One row of the Activity list: a lone transaction, or a collapsed group of them. */
sealed interface ListEntry {
    /** The transaction that places this entry in the list (date headers, sort position). */
    val anchor: Transaction

    data class Single(val transaction: Transaction) : ListEntry {
        override val anchor get() = transaction
    }

    /** [items] are the group's members that passed the filter, in list order; [bucket] as given to [ListEntries.build]. */
    data class Group(val groupId: Long, val items: List<Transaction>, val bucket: Any? = null) : ListEntry {
        override val anchor get() = items.first()

        /** Unique within one list, also when a group is split across buckets. */
        val key: String get() = "g$groupId-$bucket"
    }
}

object ListEntries {
    /**
     * Collapses grouped transactions into one entry at the position of the group's first member in [sorted]
     * (its newest when sorted newest first). Only [knownGroups] are collapsed; anything else stays a single row.
     * Members in different [bucket]s (say, months under month headers) become separate entries, so a group never
     * shows one month's spending under another month.
     */
    fun build(sorted: List<Transaction>, knownGroups: Set<Long>, bucket: (Transaction) -> Any? = { null }): List<ListEntry> {
        val members = sorted.filter { it.groupId in knownGroups }.groupBy { it.groupId!! to bucket(it) }
        val emitted = HashSet<Pair<Long, Any?>>()
        val out = ArrayList<ListEntry>(sorted.size)
        for (t in sorted) {
            val g = t.groupId
            if (g == null || g !in knownGroups) {
                out += ListEntry.Single(t)
            } else {
                val k = g to bucket(t)
                if (emitted.add(k)) out += ListEntry.Group(g, members.getValue(k), k.second)
            }
        }
        return out
    }
}
