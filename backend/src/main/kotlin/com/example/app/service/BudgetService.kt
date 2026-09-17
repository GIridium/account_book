package com.example.app.service

import com.example.app.dto.DeleteMutationRequest
import com.example.app.dto.SetBudgetRequest
import com.example.app.exception.AuthException
import com.example.app.model.Budget
import com.example.app.model.BudgetEntity
import com.example.app.model.UserEntity
import com.example.app.repository.BudgetRepository
import com.example.app.repository.BusinessMutationLockRepository
import com.example.app.repository.CategoryRepository
import com.example.app.repository.BillRepository
import com.example.app.security.CurrentUserProvider
import jakarta.persistence.EntityManager
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

@Service
class BudgetService(
    private val budgetRepository: BudgetRepository,
    private val billRepository: BillRepository,
    private val businessMutationLocks: BusinessMutationLockRepository,
    private val categoryRepository: CategoryRepository,
    private val currentUserProvider: CurrentUserProvider,
    private val entityManager: EntityManager,
    private val clock: Clock,
) {
    @Transactional(readOnly = true)
    fun getAllBudgets(): List<Budget> {
        val userId = currentUserProvider.currentUserId()
        val monthStart = currentMonthStart()
        return budgetRepository.findAllByUser_IdAndBookKeyOrderByCategoryCode(
            userId,
            PERSONAL_BOOK,
        ).map { it.toBudgetWithSpent(userId, monthStart) }
    }

    @Transactional
    fun setBudget(req: SetBudgetRequest): Budget {
        requirePersonalBook(req.bookKey)
        val userId = currentUserProvider.currentUserId()
        businessMutationLocks.lockBudgetCreate(
            userId,
            PERSONAL_BOOK,
            req.categoryCode!!,
        )
        val category = categoryRepository.findAccessibleByCode(req.categoryCode!!, userId)
            ?: throw resourceNotFound()
        val expectedVersion = req.expectedVersion ?: throw expectedVersionRequired()
        val target = CanonicalBudgetState.from(req)
        val existing = budgetRepository.findForMutation(
            userId,
            PERSONAL_BOOK,
            req.categoryCode,
        )
        if (existing != null) {
            if (req.mutationId == existing.lastMutationId) {
                if (CanonicalBudgetState.from(existing) != target) {
                    throw idempotencyConflict()
                }
                return existing.toBudgetWithSpent(userId)
            }
            if (expectedVersion != existing.version) {
                throw versionConflict()
            }
            existing.limitAmount = target.limit
            existing.version += 1
            existing.lastMutationId = req.mutationId!!
            existing.updatedAt = Instant.now()
            return budgetRepository.saveAndFlush(existing).toBudgetWithSpent(userId)
        }
        if (category.type != "EXPENSE") {
            throw AuthException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Expense category required for a new budget")
        }
        if (expectedVersion != 0L) {
            throw versionConflict()
        }
        return budgetRepository.saveAndFlush(
            BudgetEntity(
                categoryName = category.name,
                categoryCode = category.code,
                limitAmount = target.limit,
                user = entityManager.getReference(UserEntity::class.java, userId),
                bookKey = PERSONAL_BOOK,
                version = 1,
                lastMutationId = req.mutationId!!,
            )
        ).toBudgetWithSpent(userId)
    }

    @Transactional
    fun deleteBudget(categoryCode: String, request: DeleteMutationRequest) {
        requirePersonalBook(request.bookKey)
        if (request.mutationId == null) {
            throw AuthException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Request validation failed")
        }
        val entity = budgetRepository.findForMutation(
            currentUserProvider.currentUserId(),
            PERSONAL_BOOK,
            categoryCode,
        ) ?: throw resourceNotFound()
        val expectedVersion = request.expectedVersion ?: throw expectedVersionRequired()
        if (expectedVersion != entity.version) {
            throw versionConflict()
        }
        budgetRepository.delete(entity)
    }

    private fun requirePersonalBook(bookKey: String?) {
        if (bookKey != PERSONAL_BOOK) {
            throw AuthException(HttpStatus.BAD_REQUEST, "UNSUPPORTED_BOOK_KEY", "Unsupported book key")
        }
    }

    private fun resourceNotFound() =
        AuthException(HttpStatus.NOT_FOUND, "RESOURCE_NOT_FOUND", "Resource not found")

    private fun idempotencyConflict() =
        AuthException(HttpStatus.CONFLICT, "IDEMPOTENCY_CONFLICT", "Idempotency conflict")

    private fun versionConflict() =
        AuthException(HttpStatus.CONFLICT, "VERSION_CONFLICT", "Version conflict")

    private fun expectedVersionRequired() =
        AuthException(HttpStatus.BAD_REQUEST, "EXPECTED_VERSION_REQUIRED", "Expected version is required")

    private fun currentMonthStart(): LocalDate = LocalDate.now(clock.withZone(ZoneId.of("Asia/Shanghai"))).withDayOfMonth(1)

    private fun BudgetEntity.toBudgetWithSpent(userId: Long, monthStart: LocalDate = currentMonthStart()): Budget = toBudget().copy(
        spent = billRepository.sumExpenseAmount(userId, bookKey, categoryCode, monthStart, monthStart.plusMonths(1)) ?: BigDecimal.ZERO,
    )

    private companion object {
        const val PERSONAL_BOOK = "personal"
    }
}
