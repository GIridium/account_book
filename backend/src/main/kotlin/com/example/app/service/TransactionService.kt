package com.example.app.service

import com.example.app.dto.CreateTransactionRequest
import com.example.app.dto.UpdateTransactionRequest
import com.example.app.exception.AuthException
import com.example.app.model.BillEntity
import com.example.app.model.Transaction
import com.example.app.model.UserEntity
import com.example.app.repository.BillRepository
import com.example.app.repository.CategoryRepository
import com.example.app.security.CurrentUserProvider
import jakarta.persistence.EntityManager
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class TransactionService(
    private val billRepository: BillRepository,
    private val categoryRepository: CategoryRepository,
    private val currentUserProvider: CurrentUserProvider,
    private val entityManager: EntityManager,
) {
    @Transactional(readOnly = true)
    fun findAll(): List<Transaction> =
        billRepository.findAllWithDetailsByUserId(currentUserProvider.currentUserId())
            .map { it.toTransaction() }

    @Transactional(readOnly = true)
    fun findById(id: Long): Transaction =
        billRepository.findByIdAndUserId(id, currentUserProvider.currentUserId())
            ?.toTransaction()
            ?: throw resourceNotFound()

    @Transactional
    fun create(req: CreateTransactionRequest): Transaction {
        val userId = currentUserProvider.currentUserId()
        val category = categoryRepository.findAccessibleById(req.categoryId!!, userId)
            ?: throw resourceNotFound()
        val entity = BillEntity(
            amount = req.amount!!,
            category = category,
            billDate = req.date!!,
            remark = req.remark?.trim(),
            merchant = req.merchant?.trim(),
            user = entityManager.getReference(UserEntity::class.java, userId),
        )
        return billRepository.save(entity).toTransaction()
    }

    @Transactional
    fun update(id: Long, req: UpdateTransactionRequest): Transaction {
        val userId = currentUserProvider.currentUserId()
        val entity = billRepository.findByIdAndUserId(id, userId) ?: throw resourceNotFound()
        val category = categoryRepository.findAccessibleById(req.categoryId!!, userId)
            ?: throw resourceNotFound()
        entity.amount = req.amount!!
        entity.category = category
        entity.billDate = req.date!!
        entity.remark = req.remark?.trim()
        entity.merchant = req.merchant?.trim()
        return billRepository.save(entity).toTransaction()
    }

    @Transactional
    fun delete(id: Long) {
        val entity = billRepository.findByIdAndUserId(id, currentUserProvider.currentUserId())
            ?: throw resourceNotFound()
        billRepository.delete(entity)
    }

    private fun resourceNotFound() =
        AuthException(HttpStatus.NOT_FOUND, "RESOURCE_NOT_FOUND", "Resource not found")
}
