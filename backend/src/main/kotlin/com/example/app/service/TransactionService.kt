package com.example.app.service

import com.example.app.dto.CreateTransactionRequest
import com.example.app.dto.DeleteMutationRequest
import com.example.app.dto.UpdateTransactionRequest
import com.example.app.exception.AuthException
import com.example.app.model.BillEntity
import com.example.app.model.Transaction
import com.example.app.model.UserEntity
import com.example.app.repository.BillRepository
import com.example.app.repository.BusinessMutationLockRepository
import com.example.app.repository.CategoryRepository
import com.example.app.security.CurrentUserProvider
import jakarta.persistence.EntityManager
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class TransactionService(
    private val billRepository: BillRepository,
    private val businessMutationLocks: BusinessMutationLockRepository,
    private val categoryRepository: CategoryRepository,
    private val currentUserProvider: CurrentUserProvider,
    private val entityManager: EntityManager,
) {
    @Transactional(readOnly = true)
    fun findAll(): List<Transaction> =
        billRepository.findAllWithDetailsByUserIdAndBookKey(
            currentUserProvider.currentUserId(),
            PERSONAL_BOOK,
        ).map { it.toTransaction() }

    @Transactional(readOnly = true)
    fun findById(id: Long): Transaction =
        billRepository.findByIdAndUserIdAndBookKey(
            id,
            currentUserProvider.currentUserId(),
            PERSONAL_BOOK,
        )?.toTransaction() ?: throw resourceNotFound()

    @Transactional
    fun create(request: CreateTransactionRequest): TransactionCreateResult {
        requirePersonalBook(request.bookKey!!)
        val userId = currentUserProvider.currentUserId()
        businessMutationLocks.lockTransactionCreate(
            userId,
            PERSONAL_BOOK,
            request.clientTransactionId!!,
        )
        val target = CanonicalTransactionState.from(request)
        val existing = billRepository.findByUser_IdAndBookKeyAndClientTransactionId(
            userId,
            PERSONAL_BOOK,
            request.clientTransactionId!!,
        )
        if (existing != null) {
            if (CanonicalTransactionState.from(existing) != target) {
                throw idempotencyConflict()
            }
            return TransactionCreateResult(existing.toTransaction(), created = false)
        }
        val category = categoryRepository.findAccessibleByCode(request.categoryCode!!, userId)
            ?: throw resourceNotFound()
        val entity = BillEntity(
            amount = target.amount,
            category = category,
            billDate = target.date,
            remark = target.remark,
            merchant = target.merchant,
            user = entityManager.getReference(UserEntity::class.java, userId),
            clientTransactionId = request.clientTransactionId,
            bookKey = PERSONAL_BOOK,
            version = 1,
            lastMutationId = request.mutationId!!,
        )
        return TransactionCreateResult(billRepository.saveAndFlush(entity).toTransaction(), created = true)
    }

    @Transactional
    fun update(id: Long, request: UpdateTransactionRequest): Transaction {
        requirePersonalBook(request.bookKey!!)
        val userId = currentUserProvider.currentUserId()
        val entity = billRepository.findForMutation(id, userId, PERSONAL_BOOK) ?: throw resourceNotFound()
        val category = categoryRepository.findAccessibleByCode(request.categoryCode!!, userId)
            ?: throw resourceNotFound()
        val target = CanonicalTransactionState.from(request)
        if (request.mutationId == entity.lastMutationId) {
            if (CanonicalTransactionState.from(entity) != target) {
                throw idempotencyConflict()
            }
            return entity.toTransaction()
        }
        val expectedVersion = request.expectedVersion ?: throw expectedVersionRequired()
        if (expectedVersion != entity.version) {
            throw versionConflict()
        }
        entity.amount = target.amount
        entity.category = category
        entity.billDate = target.date
        entity.remark = target.remark
        entity.merchant = target.merchant
        entity.version += 1
        entity.lastMutationId = request.mutationId!!
        return billRepository.saveAndFlush(entity).toTransaction()
    }

    @Transactional
    fun delete(id: Long, request: DeleteMutationRequest) {
        requirePersonalBook(request.bookKey)
        if (request.mutationId == null) {
            throw AuthException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Request validation failed")
        }
        val entity = billRepository.findForMutation(
            id,
            currentUserProvider.currentUserId(),
            PERSONAL_BOOK,
        ) ?: throw resourceNotFound()
        val expectedVersion = request.expectedVersion ?: throw expectedVersionRequired()
        if (expectedVersion != entity.version) {
            throw versionConflict()
        }
        billRepository.delete(entity)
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

    private companion object {
        const val PERSONAL_BOOK = "personal"
    }
}

data class TransactionCreateResult(
    val transaction: Transaction,
    val created: Boolean,
)
