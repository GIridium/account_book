package com.example.account_book.data.user

import com.example.account_book.network.model.v5.CategoryResponseDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class CategoryCatalogValidatorTest {
    @Test fun validatesOnlyExactBackendFieldsAndStableCodes() {
        val result = CategoryCatalogValidator.validate(listOf(
            CategoryResponseDto("expense.food", "餐饮", "EXPENSE", "food"),
            CategoryResponseDto("user.00000000-0000-4000-8000-000000000001", "自定义", "INCOME", null),
        ))
        assertEquals(listOf("expense.food", "user.00000000-0000-4000-8000-000000000001"), result.map { it.code })
    }

    @Test fun rejectsDuplicatesMalformedCodesTypesNamesAndIcons() {
        listOf(
            listOf(dto("expense.food"), dto("expense.food")),
            listOf(dto("expense.FOOD")), listOf(dto("other")), listOf(dto("expense.food", type = "INCOME")),
            listOf(dto("expense.food", name = " bad")), listOf(dto("expense.food", name = "x\u0000")),
            listOf(dto("expense.food", icon = " bad")), listOf(dto("user.not-a-uuid")),
        ).forEach { input -> assertThrows(IllegalArgumentException::class.java) { CategoryCatalogValidator.validate(input) } }
    }

    private fun dto(code: String, name: String = "Food", type: String = "EXPENSE", icon: String? = null) =
        CategoryResponseDto(code, name, type, icon)
}
