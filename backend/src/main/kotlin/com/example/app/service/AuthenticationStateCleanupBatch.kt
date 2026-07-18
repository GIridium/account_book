package com.example.app.service

import com.example.app.repository.AuthSessionRepository
import com.example.app.repository.RefreshTokenRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Service
class AuthenticationStateCleanupBatch(
    private val refreshTokens: RefreshTokenRepository,
    private val sessions: AuthSessionRepository,
    private val clock: Clock,
) {
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun cleanBatch(batchSize: Int = 100): CleanupResult {
        require(batchSize in 1..1000) { "cleanup batch size is invalid" }
        val now = clock.instant()
        var remaining = batchSize
        var deletedTokens = 0
        refreshTokens.findExpiredForCleanup(now, remaining).forEach { token ->
            if (!refreshTokens.existsByReplacedBy_Id(token.id)) {
                refreshTokens.delete(token)
                refreshTokens.flush()
                deletedTokens += 1
                remaining -= 1
            }
        }

        var deletedSessions = 0
        if (remaining > 0) {
            sessions.findCleanupCandidates(now, remaining).forEach { session ->
                if (!refreshTokens.existsBySession_Id(session.id)) {
                    sessions.delete(session)
                    sessions.flush()
                    deletedSessions += 1
                    remaining -= 1
                }
            }
        }
        return CleanupResult(deletedTokens, deletedSessions)
    }

    data class CleanupResult(
        val deletedTokens: Int,
        val deletedSessions: Int,
    ) {
        val totalDeleted: Int = deletedTokens + deletedSessions
    }
}
