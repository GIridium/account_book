package com.example.app.service

import com.example.app.repository.AuthRateLimitBucketRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@Service
class AuthRateLimitBucketTransaction(
    private val repository: AuthRateLimitBucketRepository,
) {
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun consume(
        action: String,
        dimension: String,
        keyMac: ByteArray,
        windowStart: Instant,
        windowEnd: Instant,
        now: Instant,
        limit: Int,
        minimumIntervalSeconds: Long,
    ): AuthRateLimitBucketRepository.BucketDecision =
        repository.consume(
            action,
            dimension,
            keyMac,
            windowStart,
            windowEnd,
            now,
            limit,
            minimumIntervalSeconds,
        )

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun deleteExpiredBatch(now: Instant, limit: Int): Int =
        repository.deleteExpiredBatch(now, limit)
}
