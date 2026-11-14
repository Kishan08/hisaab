package app.hisaab.parser

import java.time.ZoneId

/**
 * A user-defined template (Settings › SMS › Custom rules). [bodyRegex] uses named groups:
 * `amount` (required), and optionally `merchant`, `account`, `ref`, `date`.
 */
data class CustomRule(
    val id: Long,
    val name: String,
    /** Empty matches any sender. */
    val senderRegex: String,
    val bodyRegex: String,
    val direction: Direction,
) {
    internal val sender: Regex? = senderRegex.trim().takeIf { it.isNotEmpty() }?.let { runCatching { Regex(it, RegexOption.IGNORE_CASE) }.getOrNull() }
    internal val body: Regex? = runCatching { Regex(bodyRegex, RegexOption.IGNORE_CASE) }.getOrNull()

    /** Null when the rule is usable; otherwise a message to show the user. */
    fun problem(): String? = when {
        senderRegex.isNotBlank() && sender == null -> "Sender pattern isn't a valid regular expression"
        body == null -> "Message pattern isn't a valid regular expression"
        "(?<amount>" !in bodyRegex -> "Message pattern needs an (?<amount>…) group"
        else -> null
    }
}

class SmsParser(private val customRules: List<CustomRule> = emptyList()) {

    private class Match(val id: String, val direction: Direction, val groups: MatchGroupCollection, val bank: Bank?, val institution: String?, val accountKind: AccountKind?, val channel: Channel? = null)

    /**
     * @param allowUnknownSender true for text the user pasted or imported: personal/unknown senders are accepted
     * (with lower confidence). Live and inbox SMS from phone numbers are always ignored.
     */
    fun parse(sms: SmsMessage, zone: ZoneId, allowUnknownSender: Boolean = false): ParseOutcome {
        val sender = SenderResolver.resolve(sms.sender)
        val body = sms.body.trim().replace(Regex("""\s+"""), " ")
        val custom = matchCustom(sms.sender, body)

        if (custom == null && sender.isPersonal && !allowUnknownSender) return ParseOutcome.NotFinancial(RejectReason.PERSONAL_SENDER)
        FinancialPrefilter.reject(body)?.let { return ParseOutcome.NotFinancial(it) }

        val match = custom ?: matchTemplate(body, sender.bank, tryAllBanks = allowUnknownSender && sender.bank == null)
        val direction = match?.direction ?: Classifier.direction(body) ?: return ParseOutcome.NotFinancial(RejectReason.NO_DIRECTION)
        val amounts = Extract.amounts(body)
        val amount = match?.group("amount")?.let(Extract::amountToMinor) ?: amounts.amountMinor
            ?: return ParseOutcome.NotFinancial(RejectReason.NO_AMOUNT)
        val mask = match?.group("account")?.takeLast(4) ?: Extract.accountMask(body)
        val bank = match?.bank ?: sender.bank
        // Unknown business senders (shops, apps) often echo payments the bank also reports. Only trust them with an account number.
        if (bank == null && custom == null && !allowUnknownSender && mask == null) return ParseOutcome.NotFinancial(RejectReason.UNKNOWN_SENDER)

        val merchant = Extract.cleanMerchant(match?.group("merchant")) ?: Extract.merchant(body)
        val ref = match?.group("ref")
        val upiRef = ref?.takeIf { it.length == 12 && it.all(Char::isDigit) } ?: Extract.upiRef(body)
        val bankRef = ref?.takeIf { it != upiRef } ?: Extract.bankRef(body, upiRef)
        val dateParts = match?.group("date")?.let(Extract::dateTime)?.let { p ->
            if (p.time == null) p.copy(time = Extract.dateTime(body).time) else p
        } ?: Extract.dateTime(body)

        val kind = Classifier.kind(body, direction)
        val confidence = (
            40 + (if (bank != null) 20 else 0) + (if (match != null) 20 else 0) + (if (mask != null) 10 else 0) +
                (if (merchant != null) 5 else 0) + (if (upiRef != null || bankRef != null) 5 else 0)
            ).coerceAtMost(99)

        return ParseOutcome.Parsed(
            ParsedSms(
                direction = direction,
                kind = kind,
                channel = match?.channel?.takeIf { kind != SmsKind.ATM_WITHDRAWAL } ?: Classifier.channel(body, kind),
                amountMinor = amount,
                currency = "INR",
                bank = bank,
                institution = match?.institution ?: bank?.displayName,
                accountMask = mask,
                accountKind = match?.accountKind ?: Classifier.accountKind(body),
                merchant = merchant,
                upiRef = upiRef,
                bankRef = bankRef,
                balanceMinor = amounts.balanceMinor,
                occurredAtMillis = Extract.occurredAt(dateParts, sms.receivedAtMillis, zone),
                confidence = confidence,
                templateId = match?.id ?: "generic",
            ),
        )
    }

    private fun Match.group(name: String): String? = try {
        groups[name]?.value?.trim()?.takeIf { it.isNotEmpty() }
    } catch (e: IllegalArgumentException) {
        null // the pattern has no group with this name
    }

    private fun matchCustom(rawSender: String, body: String): Match? {
        for (rule in customRules) {
            if (rule.problem() != null) continue
            if (rule.sender != null && !rule.sender.containsMatchIn(rawSender)) continue
            val m = rule.body!!.find(body) ?: continue
            return Match("custom:${rule.id}", rule.direction, m.groups, bank = null, institution = rule.name, accountKind = null)
        }
        return null
    }

    private fun matchTemplate(body: String, bank: Bank?, tryAllBanks: Boolean): Match? {
        val templates = when {
            bank != null -> listOfNotNull(BankTemplates.byBank[bank])
            tryAllBanks -> BankTemplates.all
            else -> emptyList()
        }
        for (t in templates) for (p in t.patterns) {
            val m = p.regex.find(body) ?: continue
            return Match(p.id, p.direction, m.groups, t.bank, t.bank.displayName, p.accountKind, p.channel)
        }
        return null
    }
}
