package com.example.account_book.data.user

import com.example.account_book.domain.category.Category
import com.example.account_book.network.model.v5.CategoryResponseDto
import java.util.UUID

internal object CategoryCatalogValidator {
    fun validate(rows: List<CategoryResponseDto>): List<Category> {
        require(rows.isNotEmpty() && rows.size <= MAX_ROWS) { "INVALID_CATEGORY_CATALOG" }
        val seen = HashSet<String>()
        return rows.map { row ->
            require(seen.add(row.code)) { "DUPLICATE_CATEGORY_CODE" }
            val type = when (row.type) { "INCOME" -> CategoryType.INCOME; "EXPENSE" -> CategoryType.EXPENSE; else -> throw IllegalArgumentException("INVALID_CATEGORY_TYPE") }
            validateCode(row.code, type)
            requireText(row.name, 50, "INVALID_CATEGORY_NAME")
            row.icon?.let { requireText(it, 50, "INVALID_CATEGORY_ICON") }
            Category(row.code, row.name, type, row.icon, true)
        }
    }

    private fun validateCode(code: String, type: CategoryType) {
        require(code.length <= 64) { "INVALID_CATEGORY_CODE" }
        when {
            code.startsWith("income.") -> require(type == CategoryType.INCOME && SUFFIX.matches(code.removePrefix("income.")))
            code.startsWith("expense.") -> require(type == CategoryType.EXPENSE && SUFFIX.matches(code.removePrefix("expense.")))
            code.startsWith("user.") -> {
                val value = code.removePrefix("user.")
                require(runCatching { UUID.fromString(value).toString() == value }.getOrDefault(false)) { "INVALID_CATEGORY_CODE" }
            }
            else -> throw IllegalArgumentException("INVALID_CATEGORY_CODE")
        }
    }

    private fun requireText(value: String, max: Int, message: String) {
        require(value.isNotEmpty() && value == value.trim() && value.length <= max && value.none(Char::isISOControl)) { message }
    }

    private val SUFFIX = Regex("[a-z0-9_]+")
    private const val MAX_ROWS = 512
}
