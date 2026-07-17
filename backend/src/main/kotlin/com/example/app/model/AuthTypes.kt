package com.example.app.model

enum class RefreshTokenStatus {
    ACTIVE,
    USED,
    REVOKED,
}

enum class AuthChallengeType {
    EMAIL_VERIFICATION,
    PASSWORD_RESET,
}

enum class SessionRevokeReason {
    LOGOUT,
    LOGOUT_ALL,
    PASSWORD_CHANGED,
    PASSWORD_RESET,
    ACCOUNT_DISABLED,
    REFRESH_TOKEN_REUSE,
    EXPIRED,
}
