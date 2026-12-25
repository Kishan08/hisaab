package app.hisaab.feature.transactions.editor

import app.hisaab.core.model.AccountType
import app.hisaab.core.model.BillLine
import app.hisaab.core.model.Money
import app.hisaab.core.model.MoneyFormat
import app.hisaab.core.model.sum
import app.hisaab.core.model.PaymentMethod
import app.hisaab.core.model.Transaction
import app.hisaab.core.model.TxnSource
import app.hisaab.core.model.TxnStatus
import app.hisaab.core.model.TxnType
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId

enum class FormField { AMOUNT, CATEGORY, ACCOUNT, TO_ACCOUNT }

/** The four types a person can enter by hand. EXCLUDED (failed/reversed) only comes from SMS. */
val EditableTypes = listOf(TxnType.EXPENSE, TxnType.INCOME, TxnType.REFUND, TxnType.TRANSFER)

/** Editable state of the add/edit screen. Kept free of Android types so it can be unit-tested. */
data class TransactionForm(
    val type: TxnType = TxnType.EXPENSE,
    val amountText: String = "",
    val categoryId: Long? = null,
    val accountId: Long? = null,
    val toAccountId: Long? = null,
    val paymentMethod: PaymentMethod = PaymentMethod.OTHER,
    val merchant: String = "",
    val notes: String = "",
    val date: LocalDate,
    val time: LocalTime,
    /** Income only: count it in the month after it arrived (e.g. salary paid on the 31st). */
    val countInNextMonth: Boolean = false,
    val currency: String = MoneyFormat.DEFAULT_CURRENCY,
    /** Optional group; any type can be in one (a card-bill transfer can sit with the spends it pays for). */
    val groupId: Long? = null,
    /** The bill's items, tax and charges. Expenses only. */
    val lines: List<BillLine> = emptyList(),
) {
    /** What the lines don't explain; it counts under the expense's own category. Null without lines or an amount. */
    val unexplained: Money? get() =
        if (lines.isEmpty()) null
        else try {
            MoneyFormat.parse(amountText, currency)?.let { it - lines.map { l -> l.amount }.sum() }
        } catch (_: ArithmeticException) {
            null // An absurdly large amount is still being typed.
        }

    val usesCategory: Boolean get() = type != TxnType.TRANSFER && type != TxnType.EXCLUDED

    fun attributedMonth(): YearMonth {
        val month = YearMonth.from(date)
        return if (type == TxnType.INCOME && countInNextMonth) month.plusMonths(1) else month
    }

    /** Field problems the user can fix. Category kind/existence is re-checked by the repository. */
    fun errors(): Map<FormField, String> = buildMap {
        val amount = MoneyFormat.parse(amountText, currency)
        when {
            amountText.isBlank() -> put(FormField.AMOUNT, "Enter an amount")
            amount == null -> put(FormField.AMOUNT, "Enter a valid amount, e.g. 486.50")
            !amount.isPositive -> put(FormField.AMOUNT, "Amount must be more than zero")
        }
        if (usesCategory && categoryId == null) put(FormField.CATEGORY, "Choose a category")
        if (type == TxnType.TRANSFER) {
            if (accountId == null) put(FormField.ACCOUNT, "Choose the account money left")
            when {
                toAccountId == null -> put(FormField.TO_ACCOUNT, "Choose the account money went to")
                toAccountId == accountId -> put(FormField.TO_ACCOUNT, "Choose a different account")
            }
        }
    }

    /**
     * Builds the transaction to save. Editing keeps everything the form doesn't show (source, refs, SMS sender,
     * links), so an SMS-detected transaction stays traceable after the user fixes its category.
     */
    fun toTransaction(zone: ZoneId, base: Transaction? = null): Transaction {
        check(errors().isEmpty()) { "Form has errors" }
        // The form shows minutes only; keep the original instant (seconds included) unless the user changed it.
        val unchangedTime = base != null && base.occurredAt.atZone(base.zoneId).let {
            it.toLocalDate() == date && it.toLocalTime().withSecond(0).withNano(0) == time
        }
        val occurredAt = if (unchangedTime) base!!.occurredAt else date.atTime(time).atZone(zone).toInstant()
        val txnZone = if (unchangedTime) base!!.zoneId else zone
        val merchant = merchant.trim().takeIf { it.isNotEmpty() }
        val notes = notes.trim().takeIf { it.isNotEmpty() }
        val transfer = type == TxnType.TRANSFER
        val template = base ?: Transaction(
            type = type,
            amount = MoneyFormat.parse(amountText, currency)!!,
            categoryId = null,
            occurredAt = occurredAt,
            zoneId = txnZone,
            source = TxnSource.MANUAL,
            status = TxnStatus.VERIFIED,
        )
        return template.copy(
            type = type,
            amount = MoneyFormat.parse(amountText, currency)!!,
            currency = currency,
            categoryId = if (usesCategory) categoryId else null,
            accountId = accountId,
            toAccountId = if (transfer) toAccountId else null,
            paymentMethod = if (transfer) PaymentMethod.BANK_TRANSFER else paymentMethod,
            merchant = if (transfer) null else merchant,
            notes = notes,
            occurredAt = occurredAt,
            zoneId = txnZone,
            attributedMonth = attributedMonth(),
            groupId = groupId,
            lines = if (type == TxnType.EXPENSE) lines else emptyList(),
        )
    }

    companion object {
        fun from(t: Transaction): TransactionForm {
            val local = t.occurredAt.atZone(t.zoneId)
            return TransactionForm(
                type = t.type,
                amountText = MoneyFormat.format(t.amount, t.currency, showSymbol = false).replace(",", ""),
                categoryId = t.categoryId,
                accountId = t.accountId,
                toAccountId = t.toAccountId,
                paymentMethod = t.paymentMethod,
                merchant = t.merchant.orEmpty(),
                notes = t.notes.orEmpty(),
                date = local.toLocalDate(),
                time = local.toLocalTime().withSecond(0).withNano(0),
                countInNextMonth = t.type == TxnType.INCOME && t.attributedMonth == YearMonth.from(local).plusMonths(1),
                currency = t.currency,
                groupId = t.groupId,
                lines = t.lines,
            )
        }

        /** Sensible payment method for an account, used until the user picks one themselves. */
        fun defaultMethodFor(type: AccountType?): PaymentMethod = when (type) {
            AccountType.CASH -> PaymentMethod.CASH
            AccountType.CREDIT_CARD -> PaymentMethod.CREDIT_CARD
            AccountType.WALLET -> PaymentMethod.UPI
            AccountType.SAVINGS, AccountType.CURRENT -> PaymentMethod.UPI
            AccountType.OTHER, null -> PaymentMethod.OTHER
        }
    }
}
