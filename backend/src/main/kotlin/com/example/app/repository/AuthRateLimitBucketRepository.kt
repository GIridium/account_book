package com.example.app.repository

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Repository
import java.sql.Types
import java.sql.Timestamp
import java.time.Instant

interface AuthRateLimitBucketRepository {
    fun consume(
        action: String,
        dimension: String,
        keyMac: ByteArray,
        windowStart: Instant,
        windowEnd: Instant,
        now: Instant,
        limit: Int,
        minimumIntervalSeconds: Long,
    ): BucketDecision

    data class BucketDecision(
        val allowed: Boolean,
        val requestCount: Int,
        val lastRequestAt: Instant,
    )
}

@Repository
class JdbcAuthRateLimitBucketRepository(
    private val jdbcTemplate: NamedParameterJdbcTemplate,
) : AuthRateLimitBucketRepository {
    override fun consume(
        action: String,
        dimension: String,
        keyMac: ByteArray,
        windowStart: Instant,
        windowEnd: Instant,
        now: Instant,
        limit: Int,
        minimumIntervalSeconds: Long,
    ): AuthRateLimitBucketRepository.BucketDecision {
        val parameters = MapSqlParameterSource()
            .addValue("action", action)
            .addValue("dimension", dimension)
            .addValue("keyMac", keyMac, Types.BINARY)
            .addValue("windowStart", Timestamp.from(windowStart))
            .addValue("windowEnd", Timestamp.from(windowEnd))
            .addValue("now", Timestamp.from(now))
            .addValue("limit", limit)
            .addValue("minimumIntervalSeconds", minimumIntervalSeconds)
            .addValue(
                "minimumAllowedAt",
                Timestamp.from(now.minusSeconds(minimumIntervalSeconds)),
            )

        return requireNotNull(
            jdbcTemplate.queryForObject(SQL, parameters) { result, _ ->
                AuthRateLimitBucketRepository.BucketDecision(
                    allowed = result.getBoolean("allowed"),
                    requestCount = result.getInt("request_count"),
                    lastRequestAt = result.getTimestamp("last_request_at").toInstant(),
                )
            }
        ) { "Rate limit bucket update returned no decision" }
    }

    private companion object {
        val SQL =
            """
            WITH attempted AS (
                INSERT INTO auth_rate_limit_buckets AS bucket (
                    action, dimension, key_mac, window_started_at,
                    request_count, last_request_at, expires_at
                )
                VALUES (
                    :action, :dimension, :keyMac, :windowStart,
                    1, :now, :windowEnd
                )
                ON CONFLICT (action, dimension, key_mac, window_started_at)
                DO UPDATE SET
                    request_count = bucket.request_count + 1,
                    last_request_at = :now,
                    expires_at = :windowEnd
                WHERE bucket.request_count < :limit
                  AND (
                    :minimumIntervalSeconds = 0
                    OR bucket.last_request_at <= :minimumAllowedAt
                  )
                RETURNING request_count, last_request_at, TRUE AS allowed
            )
            SELECT request_count, last_request_at, allowed
            FROM attempted
            UNION ALL
            SELECT bucket.request_count, bucket.last_request_at, FALSE AS allowed
            FROM auth_rate_limit_buckets bucket
            WHERE bucket.action = :action
              AND bucket.dimension = :dimension
              AND bucket.key_mac = :keyMac
              AND bucket.window_started_at = :windowStart
              AND NOT EXISTS (SELECT 1 FROM attempted)
            LIMIT 1
            """.trimIndent()
    }
}
