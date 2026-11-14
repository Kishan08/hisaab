package app.hisaab.core.model

import java.math.BigDecimal
import java.math.BigInteger
import java.util.Currency

/**
 * An amount in minor units (paise for INR). Money is never a Float or Double anywhere in the app.
 * The currency lives next to the amount (on the transaction/account), not inside this value class.
 */
@JvmInline
value class Money(val minor: Long) : Comparable<Money> {
    operator fun plus(other: Money) = Money(Math.addExact(minor, other.minor))
    operator fun minus(other: Money) = Money(Math.subtractExact(minor, other.minor))
    operator fun unaryMinus() = Money(Math.negateExact(minor))
    override fun compareTo(other: Money) = minor.compareTo(other.minor)

    val isZero get() = minor == 0L
    val isPositive get() = minor > 0L
    val isNegative get() = minor < 0L

    companion object {
        val ZERO = Money(0)
    }
}

fun Iterable<Money>.sum(): Money = fold(Money.ZERO) { acc, m -> acc + m }

/** Formatting and parsing of user-facing amounts. BigDecimal is used only at this text boundary. */
object MoneyFormat {

    const val DEFAULT_CURRENCY = "INR"

    fun fractionDigits(currency: String): Int =
        runCatching { Currency.getInstance(currency).defaultFractionDigits }.getOrDefault(2).coerceAtLeast(0)

    /**
     * "₹1,23,456.50" for INR (Indian lakh/crore grouping), "USD 1,234.50" for others.
     * The fraction is shown only when non-zero unless [alwaysShowFraction] is set. Never rounds.
     */
    fun format(
        money: Money,
        currency: String = DEFAULT_CURRENCY,
        alwaysShowFraction: Boolean = false,
        showSymbol: Boolean = true,
    ): String {
        val digits = fractionDigits(currency)
        val abs = BigInteger.valueOf(money.minor).abs()
        val divisor = BigInteger.TEN.pow(digits)
        val (whole, frac) = abs.divideAndRemainder(divisor).let { it[0] to it[1] }
        val grouped = group(whole.toString(), indian = currency == "INR")
        val fraction = if (digits > 0 && (alwaysShowFraction || frac.signum() != 0)) {
            "." + frac.toString().padStart(digits, '0')
        } else {
            ""
        }
        val symbol = when {
            !showSymbol -> ""
            currency == "INR" -> "₹"
            else -> "$currency "
        }
        val sign = if (money.isNegative) "-" else ""
        return "$sign$symbol$grouped$fraction"
    }

    /**
     * Parses user input like "1,23,456.5", "₹ 499", "Rs. 1200.00". Returns null when the text is not a valid
     * non-negative amount, has more decimals than the currency allows, or doesn't fit in a Long.
     */
    fun parse(input: String, currency: String = DEFAULT_CURRENCY): Money? {
        val cleaned = input.trim()
            .replace(Regex("^(₹|INR|Rs\\.?)", RegexOption.IGNORE_CASE), "")
            .replace(",", "")
            .replace(" ", "")
        if (!AMOUNT.matches(cleaned) || cleaned == ".") return null
        val value = runCatching { BigDecimal(cleaned) }.getOrNull() ?: return null
        val digits = fractionDigits(currency)
        if (value.stripTrailingZeros().scale() > digits) return null
        return runCatching { Money(value.movePointRight(digits).longValueExact()) }.getOrNull()
    }

    /**
     * Short labels for chart axes: "₹850", "₹1.2K", "₹4.5L", "₹2Cr" (INR), "USD 3.4M" for others.
     * Rounded to one decimal with integer maths.
     */
    fun compact(money: Money, currency: String = DEFAULT_CURRENCY): String {
        val units = BigInteger.valueOf(money.minor).abs()
            .add(BigInteger.TEN.pow(fractionDigits(currency)).divide(BigInteger.valueOf(2)))
            .divide(BigInteger.TEN.pow(fractionDigits(currency))).toLong()
        val steps = if (currency == "INR") {
            listOf(1_00_00_000L to "Cr", 1_00_000L to "L", 1_000L to "K")
        } else {
            listOf(1_000_000_000L to "B", 1_000_000L to "M", 1_000L to "K")
        }
        val symbol = if (currency == "INR") "₹" else "$currency "
        val sign = if (money.isNegative) "-" else ""
        // Pick the largest unit that rounds to at least 1.0, so ₹99,960 is "₹1L" rather than "₹100K".
        val (_, suffix, tenths) = steps.map { (size, suffix) -> Triple(size, suffix, (units * 10 + size / 2) / size) }
            .firstOrNull { it.third >= 10 } ?: return "$sign$symbol$units"
        val number = if (tenths % 10 == 0L) "${tenths / 10}" else "${tenths / 10}.${tenths % 10}"
        return "$sign$symbol$number$suffix"
    }

    private val AMOUNT = Regex("^\\d*(\\.\\d*)?$")

    private fun group(digits: String, indian: Boolean): String {
        if (digits.length <= 3) return digits
        val last3 = digits.takeLast(3)
        val rest = digits.dropLast(3)
        val size = if (indian) 2 else 3
        val groups = rest.reversed().chunked(size).map { it.reversed() }.reversed()
        return groups.joinToString(",") + "," + last3
    }
}
