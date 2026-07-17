package com.example.app.exception

class RateLimitException(
    val retryAfterSeconds: Long,
) : RuntimeException("Too many requests") {
    init {
        require(retryAfterSeconds > 0)
    }
}
