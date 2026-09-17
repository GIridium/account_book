package com.example.app.service

import com.example.app.repository.AuthSessionRepository
import com.example.app.repository.AuthChallengeRepository
import com.example.app.repository.RefreshTokenRepository
import com.example.app.repository.UserRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Service
class AuthenticationStateCleanupBatch(
    private val refreshTokens: RefreshTokenRepository,
    private val sessions: AuthSessionRepository,
    private val users: UserRepository,
    private val challenges: AuthChallengeRepository,
    private val clock: Clock,
) {
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun cleanBatch(batchSize: Int = 100): CleanupResult {
        require(batchSize in 1..1000) { "cleanup batch size is invalid" }
        val now = clock.instant()
        var deletedTokens = 0
        val tokenCandidates = refreshTokens.findExpiredForCleanup(now, batchSize)
        tokenCandidates.forEach { token ->
            if (!refreshTokens.existsByReplacedBy_Id(token.id)) {
                refreshTokens.delete(token)
                refreshTokens.flush()
                deletedTokens += 1
            }
        }

        var deletedSessions = 0
        val sessionCandidates = sessions.findCleanupCandidates(now, batchSize)
        sessionCandidates.forEach { session ->
            if (!refreshTokens.existsBySession_Id(session.id)) {
                sessions.delete(session)
                sessions.flush()
                deletedSessions += 1
            }
        }

        var deletedPendingUsers = 0
        val cutoff = now.minus(PENDING_VERIFICATION_TTL)
        val pendingUserCandidates = users.findPendingVerificationCleanupCandidates(cutoff, batchSize)
        pendingUserCandidates.forEach { user ->
            val userId = requireNotNull(user.id)
            if (users.isStillEligibleForPendingVerificationCleanup(userId, cutoff)) {
                challenges.deleteAllByUser_Id(userId)
                challenges.flush()
                users.delete(user)
                users.flush()
                deletedPendingUsers += 1
            }
        }

        return CleanupResult(
            deletedTokens = deletedTokens,
            deletedSessions = deletedSessions,
            deletedPendingUsers = deletedPendingUsers,
            tokenCandidates = tokenCandidates.size,
            sessionCandidates = sessionCandidates.size,
            pendingUserCandidates = pendingUserCandidates.size,
        )
    }

    data class CleanupResult(
        val deletedTokens: Int,
        val deletedSessions: Int,
        val deletedPendingUsers: Int,
        val tokenCandidates: Int,
        val sessionCandidates: Int,
        val pendingUserCandidates: Int,
    ) {
        val totalDeleted: Int = deletedTokens + deletedSessions + deletedPendingUsers

        fun mayHaveMoreCandidates(batchSize: Int): Boolean =
            tokenCandidates >= batchSize ||
                sessionCandidates >= batchSize ||
                pendingUserCandidates >= batchSize
    }

    private companion object {
        val PENDING_VERIFICATION_TTL = java.time.Duration.ofHours(1)
    }
}
