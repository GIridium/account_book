package com.example.app.rate

import com.example.app.config.AuthProperties
import com.example.app.exception.RateLimitException
import com.example.app.exception.AuthException
import com.example.app.repository.AuthRateLimitBucketRepository
import com.example.app.service.AuthAction
import com.example.app.service.PostgresAuthRateLimiter
import com.example.app.service.AuthRateLimitBucketTransaction
import com.example.app.service.AuthRateLimitKeyHasher
import com.example.app.support.PostgresIntegrationTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.Executors

@PostgresIntegrationTest
class PostgresAuthRateLimiterTest {
    @Autowired
    private lateinit var repository: AuthRateLimitBucketRepository

    @Autowired
    private lateinit var properties: AuthProperties

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Test
    fun `register allows email 3 per hour and ip 20 per hour`() {
        val limiter = limiter()
        val subject = randomSubject()
        repeat(3) { limiter.check(AuthAction.REGISTER, subject, randomIp()) }

        val error = assertThrows(RateLimitException::class.java) {
            limiter.check(AuthAction.REGISTER, subject, randomIp())
        }
        assertTrue(error.retryAfterSeconds in 1..3600)

        val anotherSubject = randomSubject()
        val sharedIp = randomIp()
        repeat(20) { limiter.check(AuthAction.REGISTER, "$anotherSubject-$it", sharedIp) }
        assertThrows(RateLimitException::class.java) {
            limiter.check(AuthAction.REGISTER, "$anotherSubject-over", sharedIp)
        }
    }

    @Test
    fun `ip denial creates no random subject bucket`() {
        val limiter = limiter()
        val sharedIp = randomIp()
        val before = jdbcTemplate.queryForObject(
            """
            SELECT COUNT(*)
            FROM auth_rate_limit_buckets
            WHERE action = 'REGISTER' AND dimension = 'IDENTIFIER'
            """.trimIndent(),
            Int::class.java,
        )!!

        repeat(20) { index ->
            limiter.check(AuthAction.REGISTER, randomSubject("amplification-$index"), sharedIp)
        }
        assertThrows(RateLimitException::class.java) {
            limiter.check(AuthAction.REGISTER, randomSubject("amplification-denied"), sharedIp)
        }

        val after = jdbcTemplate.queryForObject(
            """
            SELECT COUNT(*)
            FROM auth_rate_limit_buckets
            WHERE action = 'REGISTER' AND dimension = 'IDENTIFIER'
            """.trimIndent(),
            Int::class.java,
        )!!
        assertEquals(20, after - before)
    }

    @Test
    fun `login forgot verification and refresh use confirmed thresholds`() {
        val limiter = limiter()
        repeat(10) { limiter.check(AuthAction.LOGIN, randomSubject("login"), randomIp()) }
        val loginSubject = randomSubject("fixed-login")
        repeat(10) { limiter.check(AuthAction.LOGIN, loginSubject, randomIp()) }
        assertThrows(RateLimitException::class.java) {
            limiter.check(AuthAction.LOGIN, loginSubject, randomIp())
        }

        val forgotSubject = randomSubject("forgot")
        repeat(3) { limiter.check(AuthAction.FORGOT_PASSWORD, forgotSubject, randomIp()) }
        assertThrows(RateLimitException::class.java) {
            limiter.check(AuthAction.FORGOT_PASSWORD, forgotSubject, randomIp())
        }

        val verifyIp = randomIp()
        repeat(30) { limiter.check(AuthAction.VERIFY_CHALLENGE, null, verifyIp) }
        assertThrows(RateLimitException::class.java) {
            limiter.check(AuthAction.VERIFY_CHALLENGE, null, verifyIp)
        }

        val session = randomSubject("session")
        repeat(10) { limiter.check(AuthAction.REFRESH, session, randomIp()) }
        assertThrows(RateLimitException::class.java) {
            limiter.check(AuthAction.REFRESH, session, randomIp())
        }
    }

    @Test
    fun `send and resend share email 3 per hour with sixty second minimum`() {
        val clock = MutableClock(Instant.parse("2026-07-18T08:00:00Z"))
        val limiter = limiter(clock)
        val email = randomSubject("mail")

        limiter.check(AuthAction.SEND_VERIFICATION, email, randomIp())
        assertThrows(RateLimitException::class.java) {
            limiter.check(AuthAction.SEND_VERIFICATION, email, randomIp())
        }
        clock.advanceSeconds(60)
        limiter.check(AuthAction.SEND_VERIFICATION, email, randomIp())
        clock.advanceSeconds(60)
        limiter.check(AuthAction.SEND_VERIFICATION, email, randomIp())
        clock.advanceSeconds(60)
        assertThrows(RateLimitException::class.java) {
            limiter.check(AuthAction.SEND_VERIFICATION, email, randomIp())
        }
    }

    @Test
    fun `concurrent bucket increments cannot exceed threshold`() {
        val limiter = limiter()
        val subject = randomSubject("concurrent")
        val executor = Executors.newFixedThreadPool(12)
        try {
            val results = executor.invokeAll(
                (1..20).map { index ->
                    Callable {
                        runCatching {
                            limiter.check(AuthAction.REGISTER, subject, "10.200.0.$index")
                        }.isSuccess
                    }
                }
            )
            assertEquals(3, results.count { it.get() })
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun `stored keys are hmac and never raw subject or ip`() {
        val limiter = limiter()
        val subject = randomSubject("raw-subject")
        val ip = "10.201.1.9"
        limiter.check(AuthAction.REGISTER, subject, ip)

        val rows = jdbcTemplate.queryForList(
            "SELECT key_mac FROM auth_rate_limit_buckets WHERE action = 'REGISTER'",
            ByteArray::class.java,
        )
        assertTrue(rows.isNotEmpty())
        assertFalse(rows.any { it.contentEquals(subject.toByteArray()) })
        assertFalse(rows.any { it.contentEquals(ip.toByteArray()) })
        assertTrue(rows.all { it.size == 32 })
    }

    @Test
    fun `repository failure never produces an allowed decision`() {
        val failingRepository = object : AuthRateLimitBucketRepository {
            override fun deleteExpiredBatch(now: Instant, limit: Int): Int =
                throw IllegalStateException("test repository unavailable")

            override fun consume(
                action: String,
                dimension: String,
                keyMac: ByteArray,
                windowStart: Instant,
                windowEnd: Instant,
                now: Instant,
                limit: Int,
                minimumIntervalSeconds: Long,
            ): AuthRateLimitBucketRepository.BucketDecision =
                throw IllegalStateException("test repository unavailable")
        }
        val limiter = PostgresAuthRateLimiter(
            AuthRateLimitBucketTransaction(failingRepository),
            AuthRateLimitKeyHasher(properties),
            properties,
            Clock.systemUTC(),
        )

        val error = assertThrows(AuthException::class.java) {
            limiter.check(AuthAction.REGISTER, randomSubject(), randomIp())
        }
        assertEquals("AUTH_RATE_LIMIT_UNAVAILABLE", error.code)
    }

    private fun limiter(clock: Clock = Clock.systemUTC()) = PostgresAuthRateLimiter(
        AuthRateLimitBucketTransaction(repository),
        AuthRateLimitKeyHasher(properties),
        properties,
        clock,
    )

    private fun randomSubject(prefix: String = "subject") = "$prefix-${UUID.randomUUID()}"

    private fun randomIp(): String {
        val value = UUID.randomUUID().hashCode().toUInt().toLong()
        return "10.${(value shr 16) and 255}.${(value shr 8) and 255}.${value and 255}"
    }

    private class MutableClock(
        private var current: Instant,
    ) : Clock() {
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = this
        override fun instant(): Instant = current
        fun advanceSeconds(seconds: Long) {
            current = current.plusSeconds(seconds)
        }
    }
}
