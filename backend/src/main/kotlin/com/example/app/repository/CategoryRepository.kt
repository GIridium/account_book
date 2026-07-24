package com.example.app.repository

import com.example.app.model.CategoryEntity
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import org.springframework.stereotype.Repository

@Repository
interface CategoryRepository : JpaRepository<CategoryEntity, Long> {
    fun findByName(name: String): CategoryEntity?
    fun findByCode(code: String): CategoryEntity?

    @Query(
        """
        SELECT category FROM CategoryEntity category
        WHERE category.id = :id
          AND (category.user IS NULL OR category.user.id = :userId)
        """
    )
    fun findAccessibleById(
        @Param("id") id: Long,
        @Param("userId") userId: Long,
    ): CategoryEntity?

    @Query(
        """
        SELECT category FROM CategoryEntity category
        WHERE category.code = :code
          AND (category.user IS NULL OR category.user.id = :userId)
        """
    )
    fun findAccessibleByCode(
        @Param("code") code: String,
        @Param("userId") userId: Long,
    ): CategoryEntity?

    @Query(
        """
        SELECT category FROM CategoryEntity category
        WHERE category.user IS NULL OR category.user.id = :userId
        ORDER BY category.code
        """
    )
    fun findAllAccessibleByUserId(@Param("userId") userId: Long): List<CategoryEntity>
}

