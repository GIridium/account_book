package com.example.app.dto

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull

data class RegisterRequest(
    @field:NotBlank val username: String,
    @field:NotBlank val email: String,
    @field:NotNull val password: String,
    val nickname: String? = null,
)
