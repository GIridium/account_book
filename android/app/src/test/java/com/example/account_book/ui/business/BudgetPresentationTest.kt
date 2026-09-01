package com.example.account_book.ui.business

import com.example.account_book.data.user.UserSyncState
import com.example.account_book.domain.budget.Budget
import org.junit.Assert.assertEquals
import org.junit.Test

class BudgetPresentationTest {
    @Test
    fun totalsAndRemainingUseExactLongCentsAndPendingDeletesAreHidden() {
        val first = Budget("personal", "expense.food", 10_001, 2_002, 1, UserSyncState.SYNCED)
        val second = Budget("personal", "expense.transport", 20_003, 4_004, 1, UserSyncState.PENDING_UPDATE)
        val deleted = Budget("personal", "expense.other", 99_999, 99_999, 1, UserSyncState.PENDING_DELETE)

        val summary = ProductBookPresentation.budgets(listOf(deleted, second, first))

        assertEquals(30_004, summary.limitCents)
        assertEquals(6_006, summary.spentCents)
        assertEquals(23_998, summary.remainingCents)
        assertEquals(listOf("expense.food", "expense.transport"), summary.items.map { it.categoryCode })
    }

    @Test
    fun visualProgressIsDerivedLastAndClamped() {
        assertEquals(0f, ProductBookPresentation.budgetProgress(0, 0))
        assertEquals(0.5f, ProductBookPresentation.budgetProgress(50, 100))
        assertEquals(1f, ProductBookPresentation.budgetProgress(150, 100))
    }
}
