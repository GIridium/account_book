package com.example.app.service

import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration
import java.util.UUID

@Component
class AuthRateLimitCleanupJob(
    private val bucketTransaction: AuthRateLimitBucketTransaction,
    private val clock: Clock,
) {
    private val logger = LoggerFactory.getLogger(javaClass)

    @Scheduled(cron = "\${auth.rate-limit-cleanup.cron:0 */15 * * * *}", zone = "UTC")
    fun cleanExpiredBuckets() {
        val startedAt = clock.instant()
        var batches = 0
        var deleted = 0
        try {
            while (batches < MAX_BATCHES && Duration.between(startedAt, clock.instant()) < TIME_BUDGET) {
                val batchDeleted = bucketTransaction.deleteExpiredBatch(clock.instant(), BATCH_SIZE)
                batches += 1
                deleted += batchDeleted
                if (batchDeleted < BATCH_SIZE) break
            }
            if (deleted > 0) {
                logger.info(
                    "Authentication rate limit cleanup completed batches={} deleted={} elapsedMillis={}",
                    batches,
                    deleted,
                    Duration.between(startedAt, clock.instant()).toMillis(),
                )
            }
        } catch (error: Exception) {
            logger.warn(
                "Authentication rate limit cleanup failed eventId={} batch={} category={}",
                UUID.randomUUID(),
                batches + 1,
                error.javaClass.simpleName,
            )
        }
    }

    companion object {
        const val BATCH_SIZE = 100
        const val MAX_BATCHES = 20
        val TIME_BUDGET: Duration = Duration.ofSeconds(5)
    }
}
