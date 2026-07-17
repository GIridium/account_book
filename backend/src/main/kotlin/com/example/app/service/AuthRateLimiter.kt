package com.example.app.service

enum class AuthAction {
    REGISTER,
    LOGIN,
    SEND_VERIFICATION,
    FORGOT_PASSWORD,
    VERIFY_CHALLENGE,
    REFRESH,
}

interface AuthRateLimiter {
    fun check(action: AuthAction, subject: String?, clientIp: String)
}
