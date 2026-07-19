package com.example.app.rate

import com.example.app.support.PostgresIntegrationTest
import com.example.app.service.AuthRateLimitBucketTransaction
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.ApplicationContext
import org.springframework.jdbc.core.JdbcTemplate
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID

@PostgresIntegrationTest
class AuthRateLimitCleanupIntegrationTest {
    @Autowired
    private lateinit var applicationContext: ApplicationContext
    @Autowired
    private lateinit var bucketTransaction: AuthRateLimitBucketTransaction
    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Test
    fun `bounded rate limit cleanup bean is available`() {
        assertTrue(applicationContext.containsBean("authRateLimitCleanupJob"))
        assertTrue(applicationContext.containsBean("authRateLimitBucketTransaction"))
    }

    @Test
    fun `expired buckets are deleted in a bounded batch while live buckets remain`() {
        val now = Instant.now()
        val expiredKey = randomKey()
        val liveKey = randomKey()
        try {
            insertBucket(expiredKey, Instant.EPOCH.plusSeconds(60), Instant.EPOCH.plusSeconds(120))
            insertBucket(liveKey, now.minusSeconds(60), now.plusSeconds(60))

            assertEquals(1, bucketTransaction.deleteExpiredBatch(now, 1))
            assertEquals(0, countByKey(expiredKey))
            assertEquals(1, countByKey(liveKey))
        } finally {
            jdbcTemplate.update(
                "DELETE FROM auth_rate_limit_buckets WHERE key_mac = ? OR key_mac = ?",
                expiredKey,
                liveKey,
            )
        }
    }

    private fun countByKey(key: ByteArray): Int =
        requireNotNull(
            jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM auth_rate_limit_buckets WHERE key_mac = ?",
                Int::class.java,
                key,
            )
        )

    private fun insertBucket(key: ByteArray, startedAt: Instant, expiresAt: Instant) {
        jdbcTemplate.update(
            """
            INSERT INTO auth_rate_limit_buckets (
                action, dimension, key_mac, window_started_at,
                request_count, last_request_at, expires_at
            ) VALUES ('REGISTER', 'IP', ?, ?, 1, ?, ?)
            """.trimIndent(),
            key,
            Timestamp.from(startedAt),
            Timestamp.from(startedAt),
            Timestamp.from(expiresAt),
        )
    }

    private fun randomKey(): ByteArray =
        java.security.MessageDigest.getInstance("SHA-256")
            .digest(UUID.randomUUID().toString().toByteArray())
}
