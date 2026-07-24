package com.example.app.model

import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

data class Transaction(
    val id: Long,
    val bookKey: String,
    val clientTransactionId: UUID,
    val amount: BigDecimal,
    val categoryId: Long,
    val categoryCode: String,
    val categoryName: String,
    val type: String,
    val remark: String?,
    val merchant: String?,
    val date: LocalDate,
    val createdAt: Instant,
    val version: Long,
    val lastMutationId: UUID,
)
