package com.example.account_book.network.model.v5

import com.google.gson.annotations.JsonAdapter
import com.google.gson.annotations.SerializedName
import java.util.UUID

data class CreateTransactionRequestDto(
    val bookKey: String,
    val clientTransactionId: UUID,
    val mutationId: UUID,
    @field:SerializedName("amount")
    @field:JsonAdapter(PositiveMoneyWireAdapter::class)
    val amountCents: Long,
    val categoryCode: String,
    val remark: String?,
    val merchant: String?,
    val date: String,
)

data class UpdateTransactionRequestDto(
    val bookKey: String,
    val mutationId: UUID,
    val expectedVersion: Long?,
    @field:SerializedName("amount")
    @field:JsonAdapter(PositiveMoneyWireAdapter::class)
    val amountCents: Long,
    val categoryCode: String,
    val remark: String?,
    val merchant: String?,
    val date: String,
)

data class SetBudgetRequestDto(
    val bookKey: String,
    val categoryCode: String,
    @field:SerializedName("limit")
    @field:JsonAdapter(NonNegativeMoneyWireAdapter::class)
    val limitCents: Long,
    val mutationId: UUID,
    val expectedVersion: Long?,
)

data class TransactionResponseDto(
    val id: Long,
    val bookKey: String,
    val clientTransactionId: UUID,
    @field:SerializedName("amount")
    @field:JsonAdapter(PositiveMoneyWireAdapter::class)
    val amountCents: Long,
    val categoryCode: String,
    val categoryName: String,
    val type: String,
    val remark: String?,
    val merchant: String?,
    val date: String,
    val createdAt: String,
    val version: Long,
    val lastMutationId: UUID,
)

data class BudgetResponseDto(
    val bookKey: String,
    val categoryCode: String,
    @field:SerializedName("limit")
    @field:JsonAdapter(NonNegativeMoneyWireAdapter::class)
    val limitCents: Long,
    @field:SerializedName("spent")
    @field:JsonAdapter(NonNegativeMoneyWireAdapter::class)
    val spentCents: Long,
    val version: Long,
    val lastMutationId: UUID,
)

data class BudgetDeleteResponseDto(val message: String)

data class CategoryResponseDto(
    val code: String,
    val name: String,
    val type: String,
    val icon: String?,
)
