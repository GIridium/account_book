package com.example.app.dto

import java.util.UUID

data class DeleteMutationRequest(
    val bookKey: String?,
    val mutationId: UUID?,
    val expectedVersion: Long?,
)
