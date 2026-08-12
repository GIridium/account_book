package com.example.account_book.network.model.v5

import com.google.gson.JsonParseException
import com.google.gson.TypeAdapter
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.google.gson.stream.JsonWriter
import java.math.BigDecimal

internal class PositiveMoneyWireAdapter : MoneyWireAdapter(allowZero = false)

internal class NonNegativeMoneyWireAdapter : MoneyWireAdapter(allowZero = true)

internal abstract class MoneyWireAdapter(
    private val allowZero: Boolean,
) : TypeAdapter<Long>() {
    override fun write(writer: JsonWriter, value: Long?) {
        val cents = value ?: reject()
        validateCents(cents)
        writer.value(BigDecimal.valueOf(cents, FRACTION_DIGITS).setScale(FRACTION_DIGITS))
    }

    override fun read(reader: JsonReader): Long {
        if (reader.peek() != JsonToken.NUMBER) reject()
        val lexeme = reader.nextString()
        if (!DECIMAL_PATTERN.matches(lexeme)) reject()

        val value = try {
            BigDecimal(lexeme)
        } catch (_: NumberFormatException) {
            reject()
        }
        val cents = try {
            value.movePointRight(FRACTION_DIGITS).longValueExact()
        } catch (_: ArithmeticException) {
            reject()
        }
        validateCents(cents)
        return cents
    }

    private fun validateCents(cents: Long) {
        if (cents < 0 || (!allowZero && cents == 0L) || cents > MAX_CENTS) reject()
    }

    private fun reject(): Nothing = throw JsonParseException("INVALID_MONEY_WIRE")

    private companion object {
        const val FRACTION_DIGITS = 2
        const val MAX_CENTS = 999_999_999_999L
        val DECIMAL_PATTERN = Regex("(?:0|[1-9][0-9]{0,9})(?:\\.[0-9]{1,2})?")
    }
}
