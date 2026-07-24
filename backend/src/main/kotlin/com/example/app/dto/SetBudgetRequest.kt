package com.example.app.dto

import jakarta.validation.constraints.DecimalMin
import jakarta.validation.constraints.Digits
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import java.math.BigDecimal
import java.util.UUID

data class SetBudgetRequest(
    @field:NotBlank
    val bookKey: String?,

    @field:NotBlank
    val categoryCode: String?,

    @field:NotNull
    @field:DecimalMin("0.0")
    @field:Digits(integer = 10, fraction = 2)
    val limit: BigDecimal?,

    @field:NotNull
    val mutationId: UUID?,

    val expectedVersion: Long?,
)

