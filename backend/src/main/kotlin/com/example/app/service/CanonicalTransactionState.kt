package com.example.app.service

import com.example.app.dto.CreateTransactionRequest
import com.example.app.dto.UpdateTransactionRequest
import com.example.app.model.BillEntity
import java.math.BigDecimal
import java.time.LocalDate

data class CanonicalTransactionState(
    val bookKey: String,
    val amount: BigDecimal,
    val categoryCode: String,
    val remark: String?,
    val merchant: String?,
    val date: LocalDate,
) {
    companion object {
        fun from(request: CreateTransactionRequest): CanonicalTransactionState =
            of(
                bookKey = request.bookKey!!,
                amount = request.amount!!,
                categoryCode = request.categoryCode!!,
                remark = request.remark,
                merchant = request.merchant,
                date = request.date!!,
            )

        fun from(request: UpdateTransactionRequest): CanonicalTransactionState =
            of(
                bookKey = request.bookKey!!,
                amount = request.amount!!,
                categoryCode = request.categoryCode!!,
                remark = request.remark,
                merchant = request.merchant,
                date = request.date!!,
            )

        fun from(entity: BillEntity): CanonicalTransactionState =
            of(
                bookKey = entity.bookKey,
                amount = entity.amount,
                categoryCode = entity.category.code,
                remark = entity.remark,
                merchant = entity.merchant,
                date = entity.billDate,
            )

        private fun of(
            bookKey: String,
            amount: BigDecimal,
            categoryCode: String,
            remark: String?,
            merchant: String?,
            date: LocalDate,
        ) = CanonicalTransactionState(
            bookKey = bookKey,
            amount = amount.setScale(2),
            categoryCode = categoryCode,
            remark = normalizeText(remark),
            merchant = normalizeText(merchant),
            date = date,
        )

        private fun normalizeText(value: String?): String? = value?.trim()?.takeIf { it.isNotEmpty() }
    }
}
