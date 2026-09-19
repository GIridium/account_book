package com.example.account_book.ui.account

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.account_book.auth.Authenticated
import com.example.account_book.network.api.ProtectedAuthApi
import com.example.account_book.network.model.v5.AuthTokenResponseDto
import com.example.account_book.network.model.v5.ChangePasswordRequestDto
import com.example.account_book.network.model.v5.UserResponseDto
import com.example.account_book.ui.auth.AuthUiDependencies
import com.example.account_book.ui.auth.AuthViewModel
import com.example.account_book.ui.auth.AccountSummaryState
import com.example.account_book.ui.auth.FakeAuthUiCredentialStore
import com.example.account_book.ui.auth.FakeAuthUiStateMachine
import com.example.account_book.ui.auth.FakePublicAuthApi
import com.example.account_book.ui.theme.AccountBookTheme
import java.util.concurrent.atomic.AtomicInteger
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import retrofit2.Response
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Bug05AccountSummaryInstrumentedTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun accountSummaryLoadingFailureRetryAndLocalActionsStayScopedToProfile() {
        val api = ControlledProtectedAuthApi()
        val firstResponse = api.enqueue()
        val retryResponse = api.enqueue()
        var budgetActions = 0
        var bookActions = 0
        var securityActions = 0
        var issuesActions = 0
        var logoutActions = 0
        val viewModel = AuthViewModel(
            AuthUiDependencies(
                publicAuthApi = FakePublicAuthApi(),
                protectedAuthApi = api,
                credentialStore = FakeAuthUiCredentialStore(),
                stateMachine = FakeAuthUiStateMachine(Authenticated),
                deviceId = "00000000-0000-4000-8000-000000000505",
                deviceName = "BUG-05 test device",
            ),
        )

        composeRule.setContent {
            val state by viewModel.uiState.collectAsState()
            LaunchedEffect(Unit) { viewModel.loadAccountSummary(OWNER) }
            AccountBookTheme(dynamicColor = false) {
                ProfileScreen(
                    state = state,
                    onOpenSecurity = { securityActions += 1 },
                    onOpenBudget = { budgetActions += 1 },
                    onOpenBookManagement = { bookActions += 1 },
                    onOpenIssues = { issuesActions += 1 },
                    onShowLogout = { logoutActions += 1 },
                    onCurrentDeviceLogout = {},
                    onDismissLogout = {},
                    onRetryAccountSummary = { viewModel.retryAccountSummary(OWNER) },
                )
            }
        }

        composeRule.waitUntil { api.requests.get() == 1 }
        composeRule.onNodeWithText("正在加载账户信息").assertIsDisplayed()
        composeRule.onAllNodesWithText("服务暂时不可用，请稍后重试。", substring = false).assertCountEquals(0)
        composeRule.onNodeWithText("预算设置").performClick()
        composeRule.onNodeWithText("账本管理").performClick()
        composeRule.onNodeWithText("账户与安全").performClick()
        composeRule.onNodeWithText("数据更新问题").performClick()
        composeRule.onNodeWithText("退出登录").assertIsEnabled().performClick()
        composeRule.runOnIdle {
            assertEquals(1, budgetActions)
            assertEquals(1, bookActions)
            assertEquals(1, securityActions)
            assertEquals(1, issuesActions)
            assertEquals(1, logoutActions)
            assertEquals(1, api.requests.get())
        }

        firstResponse.completeExceptionally(IOException("controlled transport failure"))
        composeRule.waitUntil { viewModel.uiState.value.accountSummaryState == AccountSummaryState.RETRYABLE_FAILURE }
        composeRule.onNodeWithText("账户信息暂时无法加载。").assertIsDisplayed()
        composeRule.onNodeWithText("重试").performClick()
        composeRule.waitUntil { api.requests.get() == 2 }
        retryResponse.complete(
            Response.success(
                UserResponseDto(
                    OWNER,
                    "owner-name",
                    "owner@example.invalid",
                    "Owner",
                    "ACTIVE",
                    "2026-09-07T00:00:00Z",
                ),
            ),
        )
        composeRule.waitUntil { viewModel.uiState.value.accountSummaryState == AccountSummaryState.LOADED }
        composeRule.onNodeWithText("Owner").assertIsDisplayed()
        composeRule.runOnIdle { assertEquals(2, api.requests.get()) }
    }

    private class ControlledProtectedAuthApi : ProtectedAuthApi {
        val requests = AtomicInteger()
        private val responses = ArrayDeque<CompletableDeferred<Response<UserResponseDto>>>()

        fun enqueue(): CompletableDeferred<Response<UserResponseDto>> =
            CompletableDeferred<Response<UserResponseDto>>().also(responses::addLast)

        override suspend fun me(): Response<UserResponseDto> {
            requests.incrementAndGet()
            return responses.removeFirst().await()
        }

        override suspend fun logout(): Response<Unit> = error("NOT_USED")

        override suspend fun logoutAll(): Response<Unit> = error("NOT_USED")

        override suspend fun changePassword(request: ChangePasswordRequestDto): Response<AuthTokenResponseDto> = error("NOT_USED")
    }

    private companion object {
        const val OWNER = "00000000-0000-4000-8000-000000000505"
    }
}
