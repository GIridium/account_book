package com.example.app.model

import java.math.BigDecimal
import java.util.UUID

data class Budget(
    val category: String, // Budget category name
    val limit: BigDecimal,
    val spent: BigDecimal = BigDecimal.ZERO, // Optional: could be 0 as frontend calculates it
    val bookKey: String = "personal",
    val categoryCode: String = category,
    val version: Long = 1,
    val lastMutationId: UUID = UUID.randomUUID(),
)

