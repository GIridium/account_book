package com.example.app.repository

import com.example.app.model.UserEntity
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import org.springframework.stereotype.Repository
import java.time.Instant

@Repository
interface UserRepository : JpaRepository<UserEntity, Long> {
    fun findByUsername(username: String): UserEntity?
    fun findByUsernameNormalized(usernameNormalized: String): UserEntity?
    fun findByEmailNormalized(emailNormalized: String): UserEntity?
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT user FROM UserEntity user WHERE user.emailNormalized = :emailNormalized")
    fun findByEmailNormalizedForUpdate(@Param("emailNormalized") emailNormalized: String): UserEntity?

    @Query(
        value = """
            SELECT user_row.*
            FROM users user_row
            WHERE user_row.account_status = 'PENDING_VERIFICATION'
              AND user_row.email_verified_at IS NULL
              AND user_row.created_at <= :cutoff
              AND NOT EXISTS (
                  SELECT 1 FROM auth_sessions session_row
                  WHERE session_row.user_id = user_row.id
              )
              AND NOT EXISTS (
                  SELECT 1
                  FROM refresh_tokens token_row
                  JOIN auth_sessions session_row ON session_row.id = token_row.session_id
                  WHERE session_row.user_id = user_row.id
              )
              AND NOT EXISTS (SELECT 1 FROM bills bill_row WHERE bill_row.user_id = user_row.id)
              AND NOT EXISTS (SELECT 1 FROM budgets budget_row WHERE budget_row.user_id = user_row.id)
              AND NOT EXISTS (SELECT 1 FROM categories category_row WHERE category_row.user_id = user_row.id)
              AND NOT EXISTS (SELECT 1 FROM saving_goals goal_row WHERE goal_row.user_id = user_row.id)
              AND NOT EXISTS (SELECT 1 FROM shared_books book_row WHERE book_row.creator_id = user_row.id)
              AND NOT EXISTS (SELECT 1 FROM shared_book_members member_row WHERE member_row.user_id = user_row.id)
            ORDER BY user_row.created_at ASC, user_row.id ASC
            FOR UPDATE SKIP LOCKED
            LIMIT :limit
        """,
        nativeQuery = true,
    )
    fun findPendingVerificationCleanupCandidates(
        @Param("cutoff") cutoff: Instant,
        @Param("limit") limit: Int,
    ): List<UserEntity>

    @Query(
        value = """
            SELECT CASE WHEN EXISTS (
                SELECT 1
                FROM users user_row
                WHERE user_row.id = :userId
                  AND user_row.account_status = 'PENDING_VERIFICATION'
                  AND user_row.email_verified_at IS NULL
                  AND user_row.created_at <= :cutoff
                  AND NOT EXISTS (
                      SELECT 1 FROM auth_sessions session_row
                      WHERE session_row.user_id = user_row.id
                  )
                  AND NOT EXISTS (
                      SELECT 1
                      FROM refresh_tokens token_row
                      JOIN auth_sessions session_row ON session_row.id = token_row.session_id
                      WHERE session_row.user_id = user_row.id
                  )
                  AND NOT EXISTS (SELECT 1 FROM bills bill_row WHERE bill_row.user_id = user_row.id)
                  AND NOT EXISTS (SELECT 1 FROM budgets budget_row WHERE budget_row.user_id = user_row.id)
                  AND NOT EXISTS (SELECT 1 FROM categories category_row WHERE category_row.user_id = user_row.id)
                  AND NOT EXISTS (SELECT 1 FROM saving_goals goal_row WHERE goal_row.user_id = user_row.id)
                  AND NOT EXISTS (SELECT 1 FROM shared_books book_row WHERE book_row.creator_id = user_row.id)
                  AND NOT EXISTS (SELECT 1 FROM shared_book_members member_row WHERE member_row.user_id = user_row.id)
            ) THEN TRUE ELSE FALSE END
        """,
        nativeQuery = true,
    )
    fun isStillEligibleForPendingVerificationCleanup(
        @Param("userId") userId: Long,
        @Param("cutoff") cutoff: Instant,
    ): Boolean

    fun existsByUsernameNormalized(usernameNormalized: String): Boolean
    fun existsByEmailNormalized(emailNormalized: String): Boolean
}

