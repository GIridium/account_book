package com.example.app.service

import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

@Component
class TokenCleanupJob(
    private val cleanupBatch: AuthenticationStateCleanupBatch,
) {
    private val logger = LoggerFactory.getLogger(javaClass)

    @Scheduled(cron = "\${auth.cleanup.cron:0 0 * * * *}", zone = "UTC")
    fun cleanExpiredAuthenticationState() {
        cleanExpiredAuthenticationState(System::nanoTime)
    }

    internal fun cleanExpiredAuthenticationState(nanoTime: () -> Long) {
        val deadline = nanoTime() + TIME_BUDGET_NANOS
        var deletedTokens = 0
        var deletedSessions = 0
        try {
            repeat(MAX_BATCHES) {
                if (nanoTime() >= deadline) {
                    logResult(deletedTokens, deletedSessions)
                    return
                }
                val result = cleanupBatch.cleanBatch(BATCH_SIZE)
                deletedTokens += result.deletedTokens
                deletedSessions += result.deletedSessions
                if (!result.mayHaveMoreCandidates(BATCH_SIZE)) {
                    logResult(deletedTokens, deletedSessions)
                    return
                }
            }
            logResult(deletedTokens, deletedSessions)
        } catch (error: Exception) {
            logger.error(
                "Authentication state cleanup batch failed category={}",
                error.javaClass.simpleName,
            )
        }
    }

    private fun logResult(deletedTokens: Int, deletedSessions: Int) {
        if (deletedTokens > 0 || deletedSessions > 0) {
            logger.info(
                "Authentication state cleanup completed: tokens={}, sessions={}",
                deletedTokens,
                deletedSessions,
            )
        }
    }

    private companion object {
        const val BATCH_SIZE = 100
        const val MAX_BATCHES = 20
        const val TIME_BUDGET_NANOS = 5_000_000_000L
    }
}
