package app.hisaab.parser

import java.security.MessageDigest

data class SenderInfo(
    /** The DLT header without the operator prefix/suffix, e.g. "HDFCBK" from "AD-HDFCBK-S". */
    val code: String,
    val bank: Bank?,
    /** A phone number: a person, not a business. Bank alerts never come from these. */
    val isPersonal: Boolean,
)

object SenderResolver {
    private val PHONE = Regex("""^\+?\d{10,13}$""")
    private val PREFIX = Regex("""^[A-Z]{2}-""")
    private val SUFFIX = Regex("""-[A-Z]$""")
    private val byCode: Map<String, Bank> = Bank.entries.flatMap { b -> b.senderCodes.map { it to b } }.toMap()

    fun resolve(sender: String): SenderInfo {
        val raw = sender.trim().uppercase().replace(" ", "")
        if (PHONE.matches(raw)) return SenderInfo(raw, null, isPersonal = true)
        val code = raw.replace(PREFIX, "").replace(SUFFIX, "")
        val bank = byCode[code] ?: byCode.entries.firstOrNull { (c, _) -> c.length >= 5 && code.contains(c) }?.value
        return SenderInfo(code, bank, isPersonal = false)
    }
}

object SmsFingerprint {
    /**
     * One-way SHA-256 of the normalised sender and body. Lets the app spot an SMS it has already seen
     * (inbox rescans, backups imported twice) without keeping the message itself.
     */
    fun of(sender: String, body: String): String {
        val normalized = SenderResolver.resolve(sender).code + "\n" + body.trim().replace(Regex("""\s+"""), " ").lowercase()
        val digest = MessageDigest.getInstance("SHA-256").digest(normalized.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
