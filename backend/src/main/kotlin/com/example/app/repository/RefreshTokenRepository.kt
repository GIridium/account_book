package com.example.app.repository

import com.example.app.model.RefreshTokenEntity
import com.example.app.model.RefreshTokenStatus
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
interface RefreshTokenRepository : JpaRepository<RefreshTokenEntity, UUID> {
    @Query("SELECT token.session.id FROM RefreshTokenEntity token WHERE token.id = :id")
    fun findSessionIdByTokenId(@Param("id") id: UUID): UUID?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query(
        """
        SELECT token
        FROM RefreshTokenEntity token
        JOIN FETCH token.session session
        JOIN FETCH session.user
        WHERE token.id = :id
        """
    )
    fun findByIdForUpdate(@Param("id") id: UUID): RefreshTokenEntity?

    fun findFirstBySession_IdAndStatus(
        sessionId: UUID,
        status: RefreshTokenStatus,
    ): RefreshTokenEntity?

    fun findAllBySession_IdOrderByCreatedAtAsc(sessionId: UUID): List<RefreshTokenEntity>

    fun existsBySession_Id(sessionId: UUID): Boolean
    fun existsByReplacedBy_Id(tokenId: UUID): Boolean

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query(
        """
        SELECT token
        FROM RefreshTokenEntity token
        WHERE token.expiresAt <= :now
        ORDER BY token.createdAt
        """
    )
    fun findExpiredForCleanup(
        @Param("now") now: Instant,
        pageable: Pageable,
    ): List<RefreshTokenEntity>
}
