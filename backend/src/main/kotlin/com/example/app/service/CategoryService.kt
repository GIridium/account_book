package com.example.app.service

import com.example.app.dto.CategoryResponse
import com.example.app.repository.CategoryRepository
import com.example.app.security.CurrentUserProvider
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class CategoryService(
    private val categoryRepository: CategoryRepository,
    private val currentUserProvider: CurrentUserProvider,
) {
    @Transactional(readOnly = true)
    fun getAccessibleCategories(): List<CategoryResponse> =
        categoryRepository.findAllAccessibleByUserId(currentUserProvider.currentUserId()).map {
            CategoryResponse(
                code = it.code,
                name = it.name,
                type = it.type,
                icon = it.icon,
            )
        }
}
