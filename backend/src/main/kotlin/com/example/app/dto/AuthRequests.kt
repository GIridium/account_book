package com.example.app.dto

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Pattern

data class RegisterRequest(
    @field:NotBlank val username: String = "",
    @field:NotBlank val email: String = "",
    @field:NotNull val password: String = "",
    val nickname: String? = null,
)

data class VerifyEmailRequest(
    @field:NotBlank val email: String = "",
    @field:NotBlank @field:Pattern(regexp = "\\d{6}") val code: String = "",
    @field:NotBlank val deviceId: String = "",
    @field:NotBlank val deviceName: String = "",
)

data class ResendVerificationRequest(
    @field:NotBlank val email: String = "",
)

data class LoginRequest(
    @field:NotBlank val identifier: String = "",
    @field:NotBlank val password: String = "",
    @field:NotBlank val deviceId: String = "",
    @field:NotBlank val deviceName: String = "",
)

data class RefreshRequest(
    @field:NotBlank val refreshToken: String = "",
)

data class ChangePasswordRequest(
    @field:NotBlank val currentPassword: String = "",
    @field:NotBlank val newPassword: String = "",
)

data class ForgotPasswordRequest(
    @field:NotBlank val email: String = "",
)

data class ResetPasswordRequest(
    @field:NotBlank val email: String = "",
    @field:NotBlank @field:Pattern(regexp = "\\d{6}") val code: String = "",
    @field:NotBlank val newPassword: String = "",
)
