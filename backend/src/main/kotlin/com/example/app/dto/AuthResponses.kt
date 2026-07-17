package com.example.app.dto

import com.example.app.model.AccountStatus
import com.example.app.model.UserEntity
import java.time.Instant
import java.util.UUID

data class UserResponse(
    val id: String,
    val username: String,
    val email: String?,
    val nickname: String?,
    val accountStatus: AccountStatus,
    val emailVerifiedAt: Instant?,
) {
    companion object {
        fun from(user: UserEntity) = UserResponse(
            id = requireNotNull(user.id).toString(),
            username = user.username,
            email = user.email,
            nickname = user.nickname,
            accountStatus = user.accountStatus,
            emailVerifiedAt = user.emailVerifiedAt,
        )
    }
}

data class AuthTokenResponse(
    val tokenType: String = "Bearer",
    val accessToken: String,
    val accessTokenExpiresInSeconds: Long,
    val refreshToken: String,
    val refreshTokenExpiresInSeconds: Long,
    val sessionId: UUID,
    val user: UserResponse,
)

data class GenericAcceptedResponse(
    val message: String = "If the account is eligible, we will send an email",
)
