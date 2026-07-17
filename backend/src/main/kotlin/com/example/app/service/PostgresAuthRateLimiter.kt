package com.example.app.service

import com.example.app.config.AuthProperties
import com.example.app.exception.RateLimitException
import com.example.app.repository.AuthRateLimitBucketRepository
import org.springframework.stereotype.Service
import java.nio.charset.StandardCharsets
import java.time.Clock
import java.time.Duration
import java.time.Instant
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.math.max

@Service
class PostgresAuthRateLimiter(
    private val repository: AuthRateLimitBucketRepository,
    private val properties: AuthProperties,
    private val clock: Clock,
) : AuthRateLimiter {
    override fun check(action: AuthAction, subject: String?, clientIp: String) {
        properties.rateLimits.validate()
        val rule = ruleFor(action)
        val now = clock.instant()
        val denials = mutableListOf<Long>()

        if (rule.subjectLimit != null) {
            require(!subject.isNullOrBlank()) { "Rate limit subject is required for $action" }
            val subjectDecision = consume(
                action = action,
                dimension = IDENTIFIER_DIMENSION,
                rawKey = subject,
                now = now,
                limit = rule.subjectLimit,
                windowSeconds = rule.windowSeconds,
                minimumIntervalSeconds = rule.minimumIntervalSeconds,
            )
            if (!subjectDecision.allowed) {
                denials += retryAfter(
                    decision = subjectDecision,
                    now = now,
                    windowSeconds = rule.windowSeconds,
                    limit = rule.subjectLimit,
                    minimumIntervalSeconds = rule.minimumIntervalSeconds,
                )
            }
        }

        val ipDecision = consume(
            action = action,
            dimension = IP_DIMENSION,
            rawKey = clientIp,
            now = now,
            limit = rule.ipLimit,
            windowSeconds = rule.windowSeconds,
            minimumIntervalSeconds = 0,
        )
        if (!ipDecision.allowed) {
            denials += retryAfter(
                decision = ipDecision,
                now = now,
                windowSeconds = rule.windowSeconds,
                limit = rule.ipLimit,
                minimumIntervalSeconds = 0,
            )
        }

        if (denials.isNotEmpty()) {
            throw RateLimitException(denials.max())
        }
    }

    private fun consume(
        action: AuthAction,
        dimension: String,
        rawKey: String,
        now: Instant,
        limit: Int,
        windowSeconds: Long,
        minimumIntervalSeconds: Long,
    ): AuthRateLimitBucketRepository.BucketDecision {
        val startSeconds = Math.floorDiv(now.epochSecond, windowSeconds) * windowSeconds
        val windowStart = Instant.ofEpochSecond(startSeconds)
        return repository.consume(
            action = action.name,
            dimension = dimension,
            keyMac = hmac("$dimension:$rawKey"),
            windowStart = windowStart,
            windowEnd = windowStart.plusSeconds(windowSeconds),
            now = now,
            limit = limit,
            minimumIntervalSeconds = minimumIntervalSeconds,
        )
    }

    private fun retryAfter(
        decision: AuthRateLimitBucketRepository.BucketDecision,
        now: Instant,
        windowSeconds: Long,
        limit: Int,
        minimumIntervalSeconds: Long,
    ): Long {
        val target = if (decision.requestCount >= limit) {
            val startSeconds = Math.floorDiv(now.epochSecond, windowSeconds) * windowSeconds
            Instant.ofEpochSecond(startSeconds).plusSeconds(windowSeconds)
        } else {
            decision.lastRequestAt.plusSeconds(minimumIntervalSeconds)
        }
        val duration = Duration.between(now, target)
        val roundedSeconds = duration.seconds + if (duration.nano > 0) 1 else 0
        return max(1, roundedSeconds)
    }

    private fun hmac(value: String): ByteArray =
        Mac.getInstance("HmacSHA256").run {
            init(
                SecretKeySpec(
                    properties.rateLimitPepper.toByteArray(StandardCharsets.UTF_8),
                    "HmacSHA256",
                )
            )
            doFinal(value.toByteArray(StandardCharsets.UTF_8))
        }

    private fun ruleFor(action: AuthAction): Rule {
        val configured = properties.rateLimits
        return when (action) {
            AuthAction.REGISTER -> Rule(
                configured.registerSubjectLimit,
                configured.registerIpLimit,
                configured.registerWindowSeconds,
            )
            AuthAction.LOGIN -> Rule(
                configured.loginSubjectLimit,
                configured.loginIpLimit,
                configured.loginWindowSeconds,
            )
            AuthAction.SEND_VERIFICATION -> Rule(
                configured.sendVerificationSubjectLimit,
                configured.sendVerificationIpLimit,
                configured.sendVerificationWindowSeconds,
                configured.sendVerificationMinimumIntervalSeconds,
            )
            AuthAction.FORGOT_PASSWORD -> Rule(
                configured.forgotPasswordSubjectLimit,
                configured.forgotPasswordIpLimit,
                configured.forgotPasswordWindowSeconds,
            )
            AuthAction.VERIFY_CHALLENGE -> Rule(
                null,
                configured.verifyChallengeIpLimit,
                configured.verifyChallengeWindowSeconds,
            )
            AuthAction.REFRESH -> Rule(
                configured.refreshSubjectLimit,
                configured.refreshIpLimit,
                configured.refreshWindowSeconds,
            )
        }
    }

    private data class Rule(
        val subjectLimit: Int?,
        val ipLimit: Int,
        val windowSeconds: Long,
        val minimumIntervalSeconds: Long = 0,
    )

    private companion object {
        const val IDENTIFIER_DIMENSION = "IDENTIFIER"
        const val IP_DIMENSION = "IP"
    }
}
