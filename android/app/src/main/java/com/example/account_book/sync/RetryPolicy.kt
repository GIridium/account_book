package com.example.account_book.sync

internal class RetryPolicy(
    private val baseDelayMillis: Long,
    private val maxDelayMillis: Long,
    private val jitterPermille: Int,
    private val randomPermille: () -> Int,
) {
    init {
        require(baseDelayMillis > 0L && maxDelayMillis >= baseDelayMillis) { "INVALID_RETRY_BOUNDS" }
        require(jitterPermille in 0..500) { "INVALID_RETRY_JITTER" }
        require(maxDelayMillis <= Long.MAX_VALUE / 1_500L) { "RETRY_BOUND_TOO_LARGE" }
    }

    fun nextAttemptAt(nowMillis: Long, retryCount: Int): Long {
        require(nowMillis >= 0L && retryCount > 0) { "INVALID_RETRY_INPUT" }
        var boundedDelay = baseDelayMillis
        repeat((retryCount - 1).coerceAtMost(63)) {
            boundedDelay = if (boundedDelay >= maxDelayMillis / 2L) maxDelayMillis else boundedDelay * 2L
        }
        val unit = randomPermille().coerceIn(0, 1_000)
        val scale = 1_000L - jitterPermille + (2L * jitterPermille * unit / 1_000L)
        val delay = (boundedDelay * scale / 1_000L).coerceIn(0L, maxDelayWithJitter())
        return if (Long.MAX_VALUE - nowMillis < delay) Long.MAX_VALUE else nowMillis + delay
    }

    private fun maxDelayWithJitter(): Long =
        maxDelayMillis * (1_000L + jitterPermille) / 1_000L
}
