package com.example.app.repository

import com.example.app.model.BillEntity
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import org.springframework.stereotype.Repository
import java.math.BigDecimal
import java.util.UUID

@Repository
interface BillRepository : JpaRepository<BillEntity, Long> {
    @Query(
        """
        SELECT b FROM BillEntity b
        LEFT JOIN FETCH b.category
        WHERE b.user.id = :userId AND b.bookKey = :bookKey
        ORDER BY b.billDate DESC
        """
    )
    fun findAllWithDetailsByUserIdAndBookKey(
        @Param("userId") userId: Long,
        @Param("bookKey") bookKey: String,
    ): List<BillEntity>

    @Query(
        """
        SELECT b FROM BillEntity b
        LEFT JOIN FETCH b.category
        WHERE b.id = :id AND b.user.id = :userId AND b.bookKey = :bookKey
        """
    )
    fun findByIdAndUserIdAndBookKey(
        @Param("id") id: Long,
        @Param("userId") userId: Long,
        @Param("bookKey") bookKey: String,
    ): BillEntity?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query(
        """
        SELECT b FROM BillEntity b
        LEFT JOIN FETCH b.category
        WHERE b.id = :id AND b.user.id = :userId AND b.bookKey = :bookKey
        """
    )
    fun findForMutation(
        @Param("id") id: Long,
        @Param("userId") userId: Long,
        @Param("bookKey") bookKey: String,
    ): BillEntity?

    fun findByUser_IdAndBookKeyAndClientTransactionId(
        userId: Long,
        bookKey: String,
        clientTransactionId: UUID,
    ): BillEntity?

    fun countByUser_IdAndBookKeyAndClientTransactionId(
        userId: Long,
        bookKey: String,
        clientTransactionId: UUID,
    ): Long

    @Query(
        """
        SELECT SUM(b.amount) FROM BillEntity b
        WHERE b.user.id = :userId
          AND b.bookKey = :bookKey
          AND b.category.code = :categoryCode
          AND b.category.type = 'EXPENSE'
          AND b.billDate >= :startDate
          AND b.billDate < :endDate
        """
    )
    fun sumExpenseAmount(
        @Param("userId") userId: Long,
        @Param("bookKey") bookKey: String,
        @Param("categoryCode") categoryCode: String,
        @Param("startDate") startDate: java.time.LocalDate,
        @Param("endDate") endDate: java.time.LocalDate,
    ): BigDecimal?
}

