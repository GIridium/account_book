package com.example.account_book.sync

import com.example.account_book.domain.budget.BudgetCents

internal object NormalizedBudgetTarget {
    fun state(bookKey: String, categoryCode: String, limitCents: Long): String = buildString {
        append("budget-v1"); field("bookKey", bookKey); field("categoryCode", categoryCode); field("limit", BudgetCents.format(limitCents))
    }
    fun delete(bookKey: String, categoryCode: String, confirmed: Boolean): String = buildString {
        append("budget-delete-v1"); field("bookKey", bookKey); field("categoryCode", categoryCode); field("confirmedSynced", confirmed.toString())
    }
    private fun StringBuilder.field(name: String, value: String) { append('|').append(name).append('=').append(value.length).append(':').append(value) }
}
