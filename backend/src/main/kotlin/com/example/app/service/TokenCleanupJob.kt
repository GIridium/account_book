package com.example.app.service

import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

@Component
class TokenCleanupJob(
    private val sessionTokenService: SessionTokenService,
) {
    private val logger = LoggerFactory.getLogger(javaClass)

    @Scheduled(cron = "\${auth.cleanup.cron:0 17 3 * * *}", zone = "UTC")
    fun cleanExpiredAuthenticationState() {
        try {
            val result = sessionTokenService.cleanupExpiredAuthenticationState(BATCH_SIZE)
            if (result.deletedTokens > 0 || result.deletedSessions > 0) {
                logger.info(
                    "Authentication state cleanup completed: tokens={}, sessions={}",
                    result.deletedTokens,
                    result.deletedSessions,
                )
            }
        } catch (ex: Exception) {
            logger.error("Authentication state cleanup batch failed", ex)
        }
    }

    private companion object {
        const val BATCH_SIZE = 100
    }
}
