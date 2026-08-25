package com.example.account_book.domain.budget

import com.example.account_book.data.user.UserDatabaseSchema
import com.example.account_book.data.user.UserSyncState

class Budget internal constructor(
    val bookKey: String,
    val categoryCode: String,
    val limitCents: Long,
    val spentCents: Long,
    val serverVersion: Long,
    val syncState: UserSyncState,
) { override fun toString(): String = "Budget(redacted)" }

class BudgetDraft(
    val bookKey: String = UserDatabaseSchema.PERSONAL_BOOK_KEY,
    val categoryCode: String,
    val limitCents: Long,
) { init { require(limitCents in 0..MAX_BUDGET_CENTS) { "BUDGET_OUT_OF_RANGE" } } }

class BudgetChange(
    val bookKey: String = UserDatabaseSchema.PERSONAL_BOOK_KEY,
    val categoryCode: String,
    val limitCents: Long,
) { init { require(limitCents in 0..MAX_BUDGET_CENTS) { "BUDGET_OUT_OF_RANGE" } } }

object BudgetCents {
    fun parse(value: String): Long {
        require(Regex("(?:0|[1-9][0-9]*)(?:\\.[0-9]{1,2})?").matches(value)) { "INVALID_BUDGET_FORMAT" }
        val parts = value.split('.')
        val whole = parts[0].toLongOrNull() ?: throw IllegalArgumentException("BUDGET_OUT_OF_RANGE")
        val fraction = when (parts.getOrNull(1)?.length ?: 0) { 0 -> 0L; 1 -> parts[1].toLong() * 10L; 2 -> parts[1].toLong(); else -> error("unreachable") }
        val cents = try { Math.addExact(Math.multiplyExact(whole, 100L), fraction) } catch (_: ArithmeticException) { throw IllegalArgumentException("BUDGET_OUT_OF_RANGE") }
        require(cents in 0..MAX_BUDGET_CENTS) { "BUDGET_OUT_OF_RANGE" }
        return cents
    }

    fun format(cents: Long): String { require(cents in 0..MAX_BUDGET_CENTS); return "${cents / 100}.${(cents % 100).toString().padStart(2, '0')}" }
}

const val MAX_BUDGET_CENTS = 999_999_999_999L
