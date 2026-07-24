package com.example.app.model

import java.math.BigDecimal
import java.util.UUID

data class Budget(
    val bookKey: String,
    val categoryCode: String,
    val limit: BigDecimal,
    val spent: BigDecimal = BigDecimal.ZERO,
    val version: Long,
    val lastMutationId: UUID,
)

