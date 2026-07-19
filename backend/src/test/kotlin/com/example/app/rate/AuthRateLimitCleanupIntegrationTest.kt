package com.example.app.rate

import com.example.app.support.PostgresIntegrationTest
import com.example.app.service.AuthRateLimitBucketTransaction
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.context.ApplicationContext
import org.springframework.jdbc.core.JdbcTemplate
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

@PostgresIntegrationTest
@ExtendWith(OutputCaptureExtension::class)
class AuthRateLimitCleanupIntegrationTest {
    @Autowired
    private lateinit var applicationContext: ApplicationContext
    @Autowired
    private lateinit var bucketTransaction: AuthRateLimitBucketTransaction
    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate
    @Autowired
    private lateinit var cleanupJob: com.example.app.service.AuthRateLimitCleanupJob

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

    @Test
    fun `scheduled cleanup drains multiple batches and never logs bucket keys`(
        output: CapturedOutput,
    ) {
        val now = Instant.now()
        val expiredKeys = (1..205).map {
            randomKey("sensitive-cleanup-key-$it")
        }
        val liveKey = randomKey("live-cleanup-key")
        try {
            expiredKeys.forEach {
                insertBucket(it, Instant.EPOCH.plusSeconds(60), Instant.EPOCH.plusSeconds(120))
            }
            insertBucket(liveKey, now.minusSeconds(60), now.plusSeconds(60))

            cleanupJob.cleanExpiredBuckets()

            assertEquals(0, countByKeys(expiredKeys))
            assertEquals(1, countByKey(liveKey))
            assertTrue(!output.out.contains("sensitive-cleanup-key"))
            assertTrue(!output.err.contains("sensitive-cleanup-key"))
        } finally {
            deleteKeys(expiredKeys + liveKey)
        }
    }

    @Test
    fun `concurrent cleanup transactions skip locked rows without duplicate counts or deadlock`() {
        drainExpiredBuckets()
        val expiredKeys = (1..250).map { randomKey("concurrent-$it") }
        expiredKeys.forEach {
            insertBucket(it, Instant.EPOCH.plusSeconds(60), Instant.EPOCH.plusSeconds(120))
        }
        val ready = CountDownLatch(2)
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val tasks: List<Callable<Int>> = (1..2).map {
                Callable<Int> {
                    ready.countDown()
                    start.await()
                    var deleted = 0
                    var complete = false
                    while (!complete) {
                        val batch = bucketTransaction.deleteExpiredBatch(Instant.now(), 100)
                        deleted += batch
                        complete = batch < 100
                    }
                    deleted
                }
            }
            val results = tasks.map(executor::submit)
            ready.await()
            start.countDown()

            assertEquals(250, results.sumOf { it.get() })
            assertEquals(0, countByKeys(expiredKeys))
        } finally {
            executor.shutdownNow()
            deleteKeys(expiredKeys)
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

    private fun countByKeys(keys: List<ByteArray>): Int =
        keys.sumOf(::countByKey)

    private fun deleteKeys(keys: List<ByteArray>) {
        keys.forEach {
            jdbcTemplate.update("DELETE FROM auth_rate_limit_buckets WHERE key_mac = ?", it)
        }
    }

    private fun drainExpiredBuckets() {
        repeat(20) {
            if (bucketTransaction.deleteExpiredBatch(Instant.now(), 100) < 100) return
        }
        error("Unable to isolate concurrent cleanup fixture within twenty batches")
    }

    private fun randomKey(marker: String = UUID.randomUUID().toString()): ByteArray =
        java.security.MessageDigest.getInstance("SHA-256")
            .digest(marker.toByteArray())
}
