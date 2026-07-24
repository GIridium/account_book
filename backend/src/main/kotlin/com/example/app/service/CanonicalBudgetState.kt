package com.example.app.service

import com.example.app.dto.SetBudgetRequest
import com.example.app.model.BudgetEntity
import java.math.BigDecimal

data class CanonicalBudgetState(
    val bookKey: String,
    val categoryCode: String,
    val limit: BigDecimal,
) {
    companion object {
        fun from(request: SetBudgetRequest) = CanonicalBudgetState(
            bookKey = request.bookKey!!,
            categoryCode = request.categoryCode!!,
            limit = request.limit!!.setScale(2),
        )

        fun from(entity: BudgetEntity) = CanonicalBudgetState(
            bookKey = entity.bookKey,
            categoryCode = entity.categoryCode,
            limit = entity.limitAmount.setScale(2),
        )
    }
}
