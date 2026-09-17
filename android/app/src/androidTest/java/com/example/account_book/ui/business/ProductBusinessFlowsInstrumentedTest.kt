package com.example.account_book.ui.business

import androidx.compose.ui.test.*
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.runBlocking
import com.example.account_book.data.user.*
import com.example.account_book.di.UserSessionComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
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
                Budget("personal", "income.salary", 90_000, 0, 1, UserSyncState.SYNCED),
            ),
            categories = listOf(Category("expense.food", "餐饮", CategoryType.EXPENSE, null, true)),
            categoryState = CategoryRefreshState.FRESH,
        )
        composeRule.setContent {
            AccountBookTheme(dynamicColor = false) { BudgetScreen(state, {}, {}, {}, {}) }
        }
        composeRule.onNodeWithText("${state.budgetMonth.year}年${state.budgetMonth.monthValue}月支出预算").assertIsDisplayed()
        composeRule.onNodeWithText("总额度 ¥100.00").assertIsDisplayed()
        composeRule.onNodeWithText("已用 ¥25.00").assertIsDisplayed()
        composeRule.onNodeWithText("剩余 ¥75.00").assertIsDisplayed()
        composeRule.onAllNodesWithText("expense.hidden", substring = true).assertCountEquals(0)
        composeRule.onAllNodesWithText("待同步", substring = true).assertCountEquals(0)
    }

    @Test
    fun transactionDateDraftScenario() = runBlocking {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val runtime = UserDatabaseManager.createForInstrumentation(context, "00000000-0000-4000-8000-000000000891")
        val user = "2530891"
        val handle = runtime.manager.open(user)
        val component = UserSessionComponent(user, handle, CoroutineScope(SupervisorJob() + Dispatchers.Default))
        val db = handle.database()
        val clock = Clock.fixed(Instant.parse("2026-09-15T16:00:00Z"), ZoneId.of("America/Los_Angeles"))
        val repo = TransactionRepository(component)
        val budgets = BudgetRepository(component, clock = clock)
        val initial = mutableStateOf<Transaction?>(null)
        val open = mutableStateOf(true)
        try {
            db.categories().insert(com.example.account_book.data.user.entity.CategoryEntity("expense.food", "Food", CategoryType.EXPENSE, null, true, 1))
            budgets.create(com.example.account_book.domain.budget.BudgetDraft(categoryCode = "expense.food", limitCents = 10000))
            composeRule.setContent {
                AccountBookTheme(dynamicColor = false) {
                    if (open.value) com.example.account_book.AddTransactionScreen(
                        listOf(Category("expense.food", "Food", CategoryType.EXPENSE, null, true)), initial.value,
                        onSave = { value ->
                            runBlocking {
                                val previous = initial.value
                                initial.value = if (previous == null) repo.create(value) else repo.update(previous.localId, previous.serverVersion,
                                    com.example.account_book.domain.transaction.TransactionChange(value.bookKey, value.amount, value.categoryCode, value.type, value.remark, value.merchant, value.occurredOn))
                            }
                            open.value = false
                        }, onDismiss = { open.value = false }, clock = clock,
                    )
                }
            }
            composeRule.onNodeWithText("发生日期：2026-09-16").assertIsDisplayed()
            composeRule.onNode(hasText("金额") and hasSetTextAction()).performTextReplacement("25.00")
            fun choose(day: String, previousMonth: Boolean = false) {
                composeRule.onNodeWithText("发生日期", substring = true).performClick()
                if (previousMonth) composeRule.onNodeWithContentDescription("Change to previous month").performClick()
                composeRule.onNodeWithText(day, substring = true, useUnmergedTree = true).performClick()
                composeRule.onNodeWithText("确定日期").performClick()
            }
            choose("Tuesday, September 1, 2026")
            composeRule.onNodeWithText("保存").performClick()
            composeRule.waitForIdle()
            assertEquals(LocalDate.of(2026,9,1), repo.list().single().occurredOn)
            assertEquals(2500L, budgets.list().single().spentCents)
            composeRule.runOnIdle { open.value = true }
            choose("Saturday, August 1, 2026", previousMonth = true)
            composeRule.onNodeWithText("保存").performClick()
            composeRule.waitForIdle()
            assertEquals(LocalDate.of(2026,8,1), repo.list().single().occurredOn)
            assertEquals(0L, budgets.list().single().spentCents)
            val operations = db.syncOperations().findByBook("personal")
            composeRule.runOnIdle { open.value = true }
            composeRule.onNodeWithText("发生日期：2026-08-01").assertIsDisplayed()
            choose("Sunday, August 2, 2026")
            composeRule.onNodeWithText("发生日期", substring = true).performClick()
            composeRule.onNodeWithText("Monday, August 3, 2026", useUnmergedTree = true).performClick()
            composeRule.onNodeWithText("取消选择").performClick()
            composeRule.onNodeWithText("发生日期：2026-08-02").assertIsDisplayed()
            composeRule.onNodeWithText("取消").performClick()
            composeRule.waitForIdle()
            assertEquals(LocalDate.of(2026,8,1), repo.list().single().occurredOn)
            assertEquals(operations, db.syncOperations().findByBook("personal"))
        } finally {
            component.blockNewReferencesAndAwaitScope()
            component.clearReferences()
            runtime.clearInstrumentationResources(setOf(user))
        }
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
