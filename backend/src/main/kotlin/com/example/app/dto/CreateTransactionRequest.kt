package com.example.app.dto

import jakarta.validation.constraints.DecimalMin
import jakarta.validation.constraints.Digits
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

data class CreateTransactionRequest(
    @field:NotBlank
    val bookKey: String?,

    @field:NotNull
    val clientTransactionId: UUID?,

    @field:NotNull
    val mutationId: UUID?,

    @field:NotNull
    @field:DecimalMin(value = "0.01", message = "amount must be greater than 0")
    @field:Digits(integer = 10, fraction = 2)
    val amount: BigDecimal?,

    @field:NotBlank
    val categoryCode: String?,

    val remark: String?,

    val merchant: String?,

    @field:NotNull
    val date: LocalDate?,
)
