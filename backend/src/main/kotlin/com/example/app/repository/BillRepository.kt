package com.example.app.repository

import com.example.app.model.BillEntity
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import org.springframework.stereotype.Repository
import java.util.UUID

@Repository
interface BillRepository : JpaRepository<BillEntity, Long> {
    @Query(
        """
        SELECT b FROM BillEntity b
        LEFT JOIN FETCH b.category
        WHERE b.user.id = :userId
        ORDER BY b.billDate DESC
        """
    )
    fun findAllWithDetailsByUserId(@Param("userId") userId: Long): List<BillEntity>

    @Query(
        """
        SELECT b FROM BillEntity b
        LEFT JOIN FETCH b.category
        WHERE b.id = :id AND b.user.id = :userId
        """
    )
    fun findByIdAndUserId(@Param("id") id: Long, @Param("userId") userId: Long): BillEntity?

    fun findByUser_IdAndBookKeyAndClientTransactionId(
        userId: Long,
        bookKey: String,
        clientTransactionId: UUID,
    ): BillEntity?

    fun existsByIdAndUser_Id(id: Long, userId: Long): Boolean
}

