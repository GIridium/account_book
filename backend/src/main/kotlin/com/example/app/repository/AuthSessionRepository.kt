package com.example.app.repository

import com.example.app.model.AuthSessionEntity
import jakarta.persistence.LockModeType
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import org.springframework.stereotype.Repository
import java.time.Instant
import java.util.UUID

@Repository
interface AuthSessionRepository : JpaRepository<AuthSessionEntity, UUID> {
    fun findByIdAndUser_Id(id: UUID, userId: Long): AuthSessionEntity?
    fun findAllByUser_Id(userId: Long): List<AuthSessionEntity>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT session FROM AuthSessionEntity session WHERE session.user.id = :userId ORDER BY session.createdAt")
    fun findAllByUserIdForUpdate(@Param("userId") userId: Long): List<AuthSessionEntity>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT session FROM AuthSessionEntity session WHERE session.id = :id")
    fun findByIdForUpdate(@Param("id") id: UUID): AuthSessionEntity?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query(
        """
        SELECT session
        FROM AuthSessionEntity session
        WHERE session.revokedAt IS NOT NULL OR session.expiresAt <= :now
        ORDER BY session.createdAt
        """
    )
    fun findCleanupCandidates(
        @Param("now") now: Instant,
        pageable: Pageable,
    ): List<AuthSessionEntity>
}
