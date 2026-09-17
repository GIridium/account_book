package com.example.app.repository

import com.example.app.model.AuthChallengeEntity
import com.example.app.model.AuthChallengeType
import jakarta.persistence.LockModeType
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import org.springframework.stereotype.Repository
import java.util.UUID

@Repository
interface AuthChallengeRepository : JpaRepository<AuthChallengeEntity, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query(
        """
        SELECT challenge
        FROM AuthChallengeEntity challenge
        WHERE challenge.user.id = :userId
          AND challenge.type = :type
          AND challenge.consumedAt IS NULL
        ORDER BY challenge.createdAt DESC
        """
    )
    fun findCurrentForUpdate(
        @Param("userId") userId: Long,
        @Param("type") type: AuthChallengeType,
        pageable: Pageable,
    ): List<AuthChallengeEntity>

    fun findAllByUser_IdAndTypeAndConsumedAtIsNull(
        userId: Long,
        type: AuthChallengeType,
    ): List<AuthChallengeEntity>

    fun deleteAllByUser_Id(userId: Long)
}
