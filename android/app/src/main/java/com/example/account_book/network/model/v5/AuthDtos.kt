package com.example.account_book.network.model.v5

import java.util.UUID

data class RegisterRequestDto(
    val username: String,
    val email: String,
    val password: String,
    val nickname: String?,
)

data class VerifyEmailRequestDto(
    val email: String,
    val code: String,
    val deviceId: String,
    val deviceName: String,
)

data class ResendVerificationRequestDto(val email: String)

data class LoginRequestDto(
    val identifier: String,
    val password: String,
    val deviceId: String,
    val deviceName: String,
)

data class RefreshRequestDto(val refreshToken: String)

data class ChangePasswordRequestDto(
    val currentPassword: String,
    val newPassword: String,
)

data class ForgotPasswordRequestDto(val email: String)

data class ResetPasswordRequestDto(
    val email: String,
    val code: String,
    val newPassword: String,
)

data class UserResponseDto(
    val id: String,
    val username: String,
    val email: String?,
    val nickname: String?,
    val accountStatus: String,
    val emailVerifiedAt: String?,
)

data class AuthTokenResponseDto(
    val tokenType: String,
    val accessToken: String,
    val accessTokenExpiresInSeconds: Long,
    val refreshToken: String,
    val refreshTokenExpiresInSeconds: Long,
    val sessionId: UUID,
    val user: UserResponseDto,
)

data class GenericAcceptedResponseDto(val message: String)
