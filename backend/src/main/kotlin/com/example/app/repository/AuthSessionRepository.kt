package com.example.app.repository

import com.example.app.model.AuthSessionEntity
import jakarta.persistence.LockModeType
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

    @Query(
        value = "SELECT pg_advisory_xact_lock(CAST(:userId AS bigint))",
        nativeQuery = true,
    )
    fun acquireUserSessionLock(@Param("userId") userId: Long)

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query(
        """
        SELECT session FROM AuthSessionEntity session
        WHERE session.user.id = :userId
          AND session.revokedAt IS NULL
          AND session.expiresAt > :now
        ORDER BY session.lastUsedAt, session.createdAt, session.id
        """
    )
    fun findActiveByUserIdForUpdate(
        @Param("userId") userId: Long,
        @Param("now") now: Instant,
    ): List<AuthSessionEntity>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT session FROM AuthSessionEntity session WHERE session.user.id = :userId ORDER BY session.createdAt")
    fun findAllByUserIdForUpdate(@Param("userId") userId: Long): List<AuthSessionEntity>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT session FROM AuthSessionEntity session WHERE session.id = :id")
    fun findByIdForUpdate(@Param("id") id: UUID): AuthSessionEntity?

    @Query(
        value = """
            SELECT session_row.*
            FROM auth_sessions session_row
            WHERE (session_row.revoked_at IS NOT NULL OR session_row.expires_at <= :now)
              AND NOT EXISTS (
                  SELECT 1
                  FROM refresh_tokens token
                  WHERE token.session_id = session_row.id
              )
            ORDER BY session_row.created_at, session_row.id
            FOR UPDATE SKIP LOCKED
            LIMIT :limit
        """,
        nativeQuery = true,
    )
    fun findCleanupCandidates(
        @Param("now") now: Instant,
        @Param("limit") limit: Int,
    ): List<AuthSessionEntity>
}
