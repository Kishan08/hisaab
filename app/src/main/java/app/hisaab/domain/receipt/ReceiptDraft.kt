package app.hisaab.domain.receipt

import app.hisaab.core.model.BillLine
import app.hisaab.core.model.Money
import app.hisaab.core.model.PaymentMethod
import java.time.LocalDate
import java.time.LocalTime

/** What the text recogniser made of a "₹", which it can't write itself. */
enum class RupeeSign {
    /** It was left out, just before this character. */
    BEFORE,

    /** It was misread as this character: "₹500" came out as "2500". */
    REPLACED,

    /** Weak evidence that it was misread as this character; either reading may be right. */
    MAYBE_REPLACED,
}

data class RupeeMark(val index: Int, val sign: RupeeSign)

/** One recognised piece of text and where it is on the (straightened) image, in pixels. */
data class OcrLine(
    val text: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val rupees: List<RupeeMark> = emptyList(),
) {
    val height: Int get() = bottom - top
}

/** Anything other than a completed payment made by the user, which the user should know before saving an expense. */
enum class ReceiptWarning { FAILED, PENDING, RECEIVED }

/** Details read from a receipt. Null means not found. Always shown to the user before anything is saved. */
data class ReceiptDraft(
    /** Null when nothing was found or the reading is doubtful; see [amountOptions]. */
    val amount: Money? = null,
    /** Other likely amounts, best first. */
    val amountOptions: List<Money> = emptyList(),
    val date: LocalDate? = null,
    val time: LocalTime? = null,
    val merchant: String? = null,
    val paymentMethod: PaymentMethod? = null,
    /** Paid by card, but the receipt doesn't say whether debit or credit; [paymentMethod] is then null. */
    val someCard: Boolean = false,
    val upiRef: String? = null,
    val warning: ReceiptWarning? = null,
    /** Items, one tax line and other charges. Categories aren't chosen yet. */
    val lines: List<BillLine> = emptyList(),
) {
    val isEmpty: Boolean get() = amount == null && amountOptions.isEmpty() && date == null && merchant == null
}
