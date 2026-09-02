package com.example.account_book.ui.business

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.account_book.data.user.CategoryRefreshState
import com.example.account_book.data.user.CategoryType
import com.example.account_book.data.user.UserSyncState
import com.example.account_book.domain.category.Category
import com.example.account_book.domain.budget.Budget
import com.example.account_book.domain.money.MoneyCents
import com.example.account_book.domain.transaction.Transaction
import com.example.account_book.ui.theme.AccountBookTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class ProductBusinessFlowsInstrumentedTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun finalTransactionRouteUsesRealStateAndHidesPendingDeletes() {
        val visible = transaction("00000000-0000-4000-8000-000000000201", "visible-entry", UserSyncState.SYNCED)
        val deleted = transaction("00000000-0000-4000-8000-000000000202", "deleted-entry", UserSyncState.PENDING_DELETE)
        val state = BusinessUiState(
            transactions = listOf(deleted, visible),
            categories = listOf(Category("expense.food", "餐饮", CategoryType.EXPENSE, null, true)),
            categoryState = CategoryRefreshState.FRESH,
        )
        composeRule.setContent {
            AccountBookTheme(dynamicColor = false) {
                TransactionScreen(state, {}, {}, {}, {})
            }
        }
        composeRule.onNodeWithText("visible-entry").assertIsDisplayed()
        composeRule.onAllNodesWithText("deleted-entry").assertCountEquals(0)
        composeRule.onAllNodesWithText("待同步", substring = true).assertCountEquals(0)
    }

    @Test
    fun missingCategoryNameUsesTheSafeReadOnlyFallback() {
        val state = BusinessUiState(
            transactions = listOf(transaction("00000000-0000-4000-8000-000000000203", "fallback", UserSyncState.SYNCED)),
            categories = emptyList(),
            categoryState = CategoryRefreshState.UNAVAILABLE,
        )
        composeRule.setContent {
            AccountBookTheme(dynamicColor = false) { HomeScreen(state) {} }
        }
        composeRule.onNodeWithText("分类暂不可用").assertIsDisplayed()
    }

    @Test
    fun budgetRouteShowsExactOverviewAndHidesPendingDeletes() {
        val state = BusinessUiState(
            budgets = listOf(
                Budget("personal", "expense.food", 10_000, 2_500, 1, UserSyncState.SYNCED),
                Budget("personal", "expense.hidden", 99_999, 99_999, 1, UserSyncState.PENDING_DELETE),
            ),
            categories = listOf(Category("expense.food", "餐饮", CategoryType.EXPENSE, null, true)),
            categoryState = CategoryRefreshState.FRESH,
        )
        composeRule.setContent {
            AccountBookTheme(dynamicColor = false) { BudgetScreen(state, {}, {}, {}, {}) }
        }
        composeRule.onNodeWithText("总额度 ¥100.00").assertIsDisplayed()
        composeRule.onNodeWithText("已用 ¥25.00").assertIsDisplayed()
        composeRule.onNodeWithText("剩余 ¥75.00").assertIsDisplayed()
        composeRule.onAllNodesWithText("expense.hidden", substring = true).assertCountEquals(0)
        composeRule.onAllNodesWithText("待同步", substring = true).assertCountEquals(0)
    }

    @Test
    fun conflictIsDiscoverableWithoutExposingQueuedTechnicalStates() {
        val conflict = transaction("00000000-0000-4000-8000-000000000204", "conflict-entry", UserSyncState.CONFLICT)
        val queued = transaction("00000000-0000-4000-8000-000000000205", "queued-entry", UserSyncState.PENDING_UPDATE)
        val state = BusinessUiState(
            transactions = listOf(conflict, queued),
            categories = listOf(Category("expense.food", "餐饮", CategoryType.EXPENSE, null, true)),
            categoryState = CategoryRefreshState.FRESH,
        )
        composeRule.setContent {
            AccountBookTheme(dynamicColor = false) { TransactionScreen(state, {}, {}, {}, {}) }
        }
        composeRule.onNodeWithText("需要处理").assertIsDisplayed()
        composeRule.onAllNodesWithText("待同步", substring = true).assertCountEquals(0)
    }

    private fun transaction(id: String, remark: String, state: UserSyncState) = Transaction(
        localId = UUID.fromString(id),
        remoteId = null,
        bookKey = "personal",
        clientTransactionId = UUID.randomUUID(),
        amount = MoneyCents.fromCents(1234),
        categoryCode = "expense.food",
        type = CategoryType.EXPENSE,
        remark = remark,
        merchant = null,
        occurredOn = LocalDate.of(2026, 9, 1),
        serverVersion = 1,
        syncState = state,
    )
}
