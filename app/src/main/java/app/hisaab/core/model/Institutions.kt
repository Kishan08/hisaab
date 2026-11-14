package app.hisaab.core.model

/** One rule for "same bank", used when SMS find an account and when a backup is merged into existing accounts. */
object Institutions {
    /** "HDFC Bank", "HDFC" and "hdfc-bank" are the same; two unknown banks match, unknown and known don't. */
    fun same(a: String?, b: String?): Boolean {
        if (a == null || b == null) return a == b
        fun norm(s: String) = s.lowercase().replace("bank", "").replace(Regex("[^a-z0-9]"), "")
        val x = norm(a)
        val y = norm(b)
        return x.isNotEmpty() && y.isNotEmpty() && (x.contains(y) || y.contains(x))
    }
}
