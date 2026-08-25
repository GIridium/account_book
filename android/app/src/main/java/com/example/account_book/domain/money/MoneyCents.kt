package com.example.account_book.domain.money

class MoneyCents private constructor(
    val cents: Long,
) {
    fun toDecimalString(): String {
        val whole = cents / CENTS_PER_UNIT
        val fraction = cents % CENTS_PER_UNIT
        return "$whole.${fraction.toString().padStart(2, '0')}"
    }

    override fun equals(other: Any?): Boolean = other is MoneyCents && cents == other.cents

    override fun hashCode(): Int = cents.hashCode()

    override fun toString(): String = "MoneyCents(redacted)"

    companion object {
        const val MAX_CENTS = 999_999_999_999L
        private const val CENTS_PER_UNIT = 100L
        private val DECIMAL_PATTERN = Regex("(?:0|[1-9][0-9]*)(?:\\.[0-9]{1,2})?")

        fun parse(value: String): MoneyCents {
            require(DECIMAL_PATTERN.matches(value)) { "INVALID_MONEY_FORMAT" }
            val separator = value.indexOf('.')
            val wholeText = if (separator < 0) value else value.substring(0, separator)
            val fractionText = if (separator < 0) "" else value.substring(separator + 1)
            val whole = wholeText.toLongOrNull() ?: throw IllegalArgumentException("MONEY_OUT_OF_RANGE")
            val fraction = when (fractionText.length) {
                0 -> 0L
                1 -> fractionText[0].digitToInt().toLong() * 10L
                2 -> fractionText.toLong()
                else -> throw IllegalArgumentException("INVALID_MONEY_FORMAT")
            }
            require(whole <= MAX_CENTS / CENTS_PER_UNIT) { "MONEY_OUT_OF_RANGE" }
            val cents = try {
                Math.addExact(Math.multiplyExact(whole, CENTS_PER_UNIT), fraction)
            } catch (_: ArithmeticException) {
                throw IllegalArgumentException("MONEY_OUT_OF_RANGE")
            }
            return fromCents(cents)
        }

        fun fromCents(cents: Long): MoneyCents {
            require(cents in 1..MAX_CENTS) { "MONEY_OUT_OF_RANGE" }
            return MoneyCents(cents)
        }
    }
}
