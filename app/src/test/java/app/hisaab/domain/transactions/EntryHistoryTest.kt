package app.hisaab.domain.transactions

import app.hisaab.core.model.PaymentMethod.CASH
import app.hisaab.core.model.PaymentMethod.CREDIT_CARD
import app.hisaab.core.model.PaymentMethod.UPI
import app.hisaab.core.model.TxnType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EntryHistoryTest {
    private val cash = Payment(CASH, null)
    private val upi = Payment(UPI, 1)
    private val card = Payment(CREDIT_CARD, 2)

    private fun entry(
        merchant: String? = null,
        category: Long? = VEG,
        parent: Long? = null,
        payment: Payment = cash,
        known: Boolean = true,
        type: TxnType = TxnType.EXPENSE,
    ) = PastEntry(type, merchant, category, parent, payment, known)

    private fun EntryHistory.pay(merchant: String = "", category: Long? = VEG, parent: Long? = null, accepts: (Payment) -> Boolean = { true }) =
        payment(TxnType.EXPENSE, merchant, category, parent, accepts)

    @Test fun `merchants are ranked by use, then recency, and keep their type`() {
        val h = EntryHistory(
            listOf(entry("Biscuit King"), entry("Big Bazaar"), entry("big bazaar"), entry("Bigbasket"), entry("Big Salary", type = TxnType.INCOME)),
        )
        assertEquals(listOf("Big Bazaar", "Biscuit King", "Bigbasket"), h.merchants(TxnType.EXPENSE, "bi"))
        assertEquals(listOf("Big Salary"), h.merchants(TxnType.INCOME, "bi"))
        assertEquals("a full name isn't offered back", emptyList<String>(), h.merchants(TxnType.EXPENSE, " BIGBASKET "))
        assertEquals(emptyList<String>(), h.merchants(TxnType.EXPENSE, " "))
    }

    @Test fun `at most five merchants are offered`() {
        assertEquals(5, EntryHistory((1..9).map { entry("Shop $it") }).merchants(TxnType.EXPENSE, "shop").size)
    }

    @Test fun `most common payment wins and a tie goes to the latest`() {
        assertEquals(cash, EntryHistory(listOf(entry(payment = upi), entry(), entry())).pay())
        assertEquals(upi, EntryHistory(listOf(entry(payment = upi), entry())).pay())
    }

    @Test fun `only the last 20 entries count`() {
        assertEquals(upi, EntryHistory(List(20) { entry(payment = upi) } + List(30) { entry() }).pay())
    }

    @Test fun `merchant beats category, then parent family, then everything`() {
        val h = EntryHistory(
            listOf(entry("Zepto", payment = card), entry(), entry(), entry(category = FRUIT, parent = GROCERIES, payment = upi)) +
                List(9) { entry(category = 99, payment = card) },
        )
        assertEquals(card, h.pay("zepto"))
        assertEquals(cash, h.pay("Someone new"))
        assertEquals("sibling subcategory", upi, h.pay(category = 50, parent = GROCERIES))
        assertEquals("parent itself", upi, h.pay(category = GROCERIES))
        assertEquals("unrelated category", card, h.pay(category = 77))
    }

    @Test fun `unknown payments are skipped and no history gives nothing`() {
        assertEquals(cash, EntryHistory(listOf(entry(payment = card, known = false), entry(payment = card, known = false), entry())).pay())
        assertNull(EntryHistory().pay())
    }

    @Test fun `a choice already made narrows the history`() {
        val h = EntryHistory(listOf(entry(), entry(), entry(payment = upi)))
        assertEquals(upi, h.pay { it.method == UPI })
        assertNull(h.pay { it.method == CREDIT_CARD })
    }

    private companion object {
        const val GROCERIES = 1L
        const val VEG = 2L
        const val FRUIT = 3L
    }
}
