package com.example.app.support

import com.example.app.exception.RateLimitException
import com.example.app.service.AuthAction
import com.example.app.service.AuthRateLimiter
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ConcurrentHashMap

class TestAuthRateLimiter : AuthRateLimiter {
    data class Check(val action: AuthAction, val subject: String?, val clientIp: String)

    val checks = CopyOnWriteArrayList<Check>()
    private val rejected = ConcurrentHashMap.newKeySet<AuthAction>()

    override fun check(action: AuthAction, subject: String?, clientIp: String) {
        checks += Check(action, subject, clientIp)
        if (action in rejected) {
            throw RateLimitException(60)
        }
    }

    fun reject(action: AuthAction) {
        rejected += action
    }

    fun reset() {
        checks.clear()
        rejected.clear()
    }
}
