package com.example.app.dto

import java.time.Instant

data class ApiErrorResponse(
    val timestamp: Instant,
    val status: Int,
    val code: String,
    val error: String,
    val message: String,
    val fieldErrors: List<FieldValidationError>
)

data class FieldValidationError(
    val field: String,
    val message: String
)
