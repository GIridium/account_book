package com.example.account_book.domain.money

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class MoneyCentsTest {
    @Test
    fun strictDecimalParsingProducesExactCentsWithoutRounding() {
        assertMoney("0.01", 1L, "0.01")
        assertMoney("1", 100L, "1.00")
        assertMoney("1.2", 120L, "1.20")
        assertMoney("1.20", 120L, "1.20")
        assertMoney("9999999999.99", 999_999_999_999L, "9999999999.99")
        assertEquals("1234567890.12", MoneyCents.fromCents(123_456_789_012L).toDecimalString())
    }

    @Test
    fun zeroNegativeWhitespaceExponentAndLooseSyntaxAreRejected() {
        listOf(
            "",
            " ",
            "0",
            "0.00",
            "-0.01",
            "+1.00",
            " 1.00",
            "1.00 ",
            "01.00",
            ".01",
            "1.",
            "1e2",
            "1E2",
            "1,00",
            "NaN",
            "Infinity",
        ).forEach(::assertRejected)
        assertThrows(IllegalArgumentException::class.java) { MoneyCents.fromCents(0L) }
        assertThrows(IllegalArgumentException::class.java) { MoneyCents.fromCents(-1L) }
    }

    @Test
    fun excessFractionRangeAndOverflowAreRejected() {
        listOf(
            "0.001",
            "1.234",
            "9999999999.999",
            "10000000000.00",
            "999999999999999999999999999999.99",
            "92233720368547758.08",
            "abc.def",
        ).forEach(::assertRejected)
        assertThrows(IllegalArgumentException::class.java) {
            MoneyCents.fromCents(1_000_000_000_000L)
        }
        assertThrows(IllegalArgumentException::class.java) {
            MoneyCents.fromCents(Long.MAX_VALUE)
        }
    }

    private fun assertMoney(source: String, cents: Long, decimal: String) {
        val money = MoneyCents.parse(source)
        assertEquals(cents, money.cents)
        assertEquals(decimal, money.toDecimalString())
        assertEquals(money, MoneyCents.fromCents(cents))
        assertEquals(money.hashCode(), MoneyCents.fromCents(cents).hashCode())
        assertEquals("MoneyCents(redacted)", money.toString())
    }

    private fun assertRejected(source: String) {
        assertThrows(IllegalArgumentException::class.java) { MoneyCents.parse(source) }
    }
}
