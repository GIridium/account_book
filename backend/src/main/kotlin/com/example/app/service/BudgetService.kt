package com.example.app.service

import com.example.app.dto.SetBudgetRequest
import com.example.app.model.Budget
import com.example.app.model.BudgetEntity
import com.example.app.model.UserEntity
import com.example.app.repository.BudgetRepository
import com.example.app.security.CurrentUserProvider
import com.example.app.exception.AuthException
import jakarta.persistence.EntityManager
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.Instant

@Service
class BudgetService(
    private val budgetRepository: BudgetRepository,
    private val currentUserProvider: CurrentUserProvider,
    private val entityManager: EntityManager,
) {
    @Transactional(readOnly = true)
    fun getAllBudgets(): List<Budget> =
        budgetRepository.findByUser_Id(currentUserProvider.currentUserId()).map {
            Budget(it.categoryName, it.limitAmount, BigDecimal.ZERO)
        }

    @Transactional
    fun setBudget(req: SetBudgetRequest): Budget {
        val userId = currentUserProvider.currentUserId()
        val existing = budgetRepository.findByUser_IdAndCategoryName(userId, req.category)
        val entity = if (existing.isPresent) {
            existing.get().apply {
                limitAmount = req.limit
                updatedAt = Instant.now()
            }
        } else {
            BudgetEntity(
                categoryName = req.category,
                limitAmount = req.limit,
                user = entityManager.getReference(UserEntity::class.java, userId),
            )
        }
        val saved = budgetRepository.save(entity)
        return Budget(saved.categoryName, saved.limitAmount)
    }

    @Transactional
    fun deleteBudget(category: String) {
        val deleted = budgetRepository.deleteByUser_IdAndCategoryName(
            currentUserProvider.currentUserId(),
            category,
        )
        if (deleted == 0L) {
            throw AuthException(
                HttpStatus.NOT_FOUND,
                "RESOURCE_NOT_FOUND",
                "Resource not found",
            )
        }
    }
}
