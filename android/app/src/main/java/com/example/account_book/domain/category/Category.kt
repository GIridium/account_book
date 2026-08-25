package com.example.account_book.domain.category

import com.example.account_book.data.user.CategoryType

class Category internal constructor(
    val code: String,
    val name: String,
    val type: CategoryType,
    val icon: String?,
    val isActive: Boolean,
) { override fun toString(): String = "Category(redacted)" }
