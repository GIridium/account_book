package com.example.app.repository

import com.example.app.model.BudgetEntity
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import org.springframework.stereotype.Repository

@Repository
interface BudgetRepository : JpaRepository<BudgetEntity, Long> {
    fun findAllByUser_IdAndBookKeyOrderByCategoryCode(
        userId: Long,
        bookKey: String,
    ): List<BudgetEntity>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query(
        """
        SELECT budget FROM BudgetEntity budget
        WHERE budget.user.id = :userId
          AND budget.bookKey = :bookKey
          AND budget.categoryCode = :categoryCode
        """
    )
    fun findForMutation(
        @Param("userId") userId: Long,
        @Param("bookKey") bookKey: String,
        @Param("categoryCode") categoryCode: String,
    ): BudgetEntity?

    fun countByUser_IdAndBookKeyAndCategoryCode(
        userId: Long,
        bookKey: String,
        categoryCode: String,
    ): Long
}

