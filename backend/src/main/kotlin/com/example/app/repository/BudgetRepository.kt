package com.example.app.repository

import com.example.app.model.BudgetEntity
import java.util.Optional
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.stereotype.Repository

@Repository
interface BudgetRepository : JpaRepository<BudgetEntity, Long> {
    fun findByUser_Id(userId: Long): List<BudgetEntity>
    fun findByUser_IdAndCategoryName(userId: Long, categoryName: String): Optional<BudgetEntity>
    fun deleteByUser_IdAndCategoryName(userId: Long, categoryName: String): Long
    fun findByUser_IdAndBookKeyAndCategoryCode(
        userId: Long,
        bookKey: String,
        categoryCode: String,
    ): Optional<BudgetEntity>
}

