package com.example.account_book.ui.auth

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.account_book.network.model.v5.AuthTokenResponseDto
import com.example.account_book.network.model.v5.UserResponseDto
import com.example.account_book.ui.theme.AccountBookTheme
import kotlinx.coroutines.CompletableDeferred
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import retrofit2.Response
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class AuthErrorDisclosureInstrumentedTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun duplicateLoginSubmissionProducesOneRequestAndControlledErrorNeverEnumeratesAccount() {
        val blocked = BlockingLoginApi()
        val fixture = AuthUiFixture(api = blocked)
        setRoot(fixture.viewModel)

        fixture.viewModel.login(TEST_IDENTIFIER, TEST_PASSWORD)
        fixture.viewModel.login(TEST_IDENTIFIER, TEST_PASSWORD)
        composeRule.waitUntil { blocked.loginCalls == 1 }
        assertEquals(1, blocked.loginCalls)
        blocked.release.complete(Unit)

        composeRule.waitUntil { !fixture.viewModel.uiState.value.isSubmitting }
        composeRule.onNodeWithText("登录信息无效，请检查后重试。").assertIsDisplayed()
        composeRule.onAllNodesWithText(TEST_IDENTIFIER, substring = true).assertCountEquals(0)
        composeRule.onAllNodesWithText("账号不存在", substring = true).assertCountEquals(0)
        composeRule.onAllNodesWithText("internal", substring = true).assertCountEquals(0)
    }

    @Test
    fun genericAcceptedFlowsIgnoreServerMessageAndVerificationSuccessUsesExactOwnerGate() {
        val fixture = AuthUiFixture()
        fixture.api.forgotResponse = Response.success(
            202,
            com.example.account_book.network.model.v5.GenericAcceptedResponseDto("account definitely exists"),
        )
        fixture.api.verifyResponse = Response.success(validAuthResponse())
        setRoot(fixture.viewModel)

        fixture.viewModel.forgotPassword(TEST_EMAIL)
        composeRule.waitUntil { fixture.api.forgotCalls == 1 && !fixture.viewModel.uiState.value.isSubmitting }
        composeRule.onNodeWithText("如果账号符合条件，重置邮件将会发送。").assertIsDisplayed()
        composeRule.onAllNodesWithText("account definitely exists", substring = true).assertCountEquals(0)

        fixture.machine.state.value = com.example.account_book.auth.AwaitingEmailVerification
        fixture.viewModel.setPendingEmailForTest(TEST_EMAIL)
        fixture.viewModel.verifyEmail(TEST_EMAIL, "654321")
        composeRule.waitUntil { fixture.machine.completedOwner != null }
        assertEquals(USER_ID, fixture.credentials.savedOwner)
        assertEquals(USER_ID, fixture.machine.completedOwner)
        assertEquals(com.example.account_book.auth.Authenticated, fixture.machine.state.value)
    }

    @Test
    fun onlineLogoutClearsLocalStateOnlyAfterServerSuccess() {
        val fixture = AuthUiFixture(initialState = com.example.account_book.auth.Authenticated)
        fixture.protectedApi.logoutResponse = Response.error(500, "{}".toErrorResponseBody())
        setRoot(fixture.viewModel)

        fixture.viewModel.onlineLogout()
        composeRule.waitUntil { fixture.protectedApi.logoutCalls == 1 && !fixture.viewModel.uiState.value.isSubmitting }
        assertEquals(0, fixture.credentials.clearCalls)
        assertEquals(com.example.account_book.auth.Authenticated, fixture.machine.state.value)
        composeRule.onNodeWithText("服务暂时不可用，请稍后重试。").assertIsDisplayed()

        fixture.protectedApi.logoutResponse = Response.success<Unit>(204, null)
        fixture.viewModel.onlineLogout()
        composeRule.waitUntil { fixture.protectedApi.logoutCalls == 2 && fixture.credentials.clearCalls == 1 }
        assertEquals(com.example.account_book.auth.SignedOut, fixture.machine.state.value)
        assertTrue(fixture.machine.localSignOutCalls == 1)
    }

    private fun setRoot(viewModel: AuthViewModel) {
        composeRule.setContent {
            AccountBookTheme(dynamicColor = false) { AuthStateRoot(viewModel) }
        }
    }

    private fun validAuthResponse() = AuthTokenResponseDto(
        tokenType = "Bearer",
        accessToken = "task16-access-marker",
        accessTokenExpiresInSeconds = 900,
        refreshToken = "task16-refresh-marker",
        refreshTokenExpiresInSeconds = 2_592_000,
        sessionId = UUID.fromString(SESSION_ID),
        user = UserResponseDto(
            id = USER_ID,
            username = "task16-user",
            email = TEST_EMAIL,
            nickname = null,
            accountStatus = "ACTIVE",
            emailVerifiedAt = "2026-08-24T00:00:00Z",
        ),
    )

    private class BlockingLoginApi : FakePublicAuthApi() {
        val release = CompletableDeferred<Unit>()

        override suspend fun login(request: com.example.account_book.network.model.v5.LoginRequestDto): Response<AuthTokenResponseDto> {
            loginCalls += 1
            release.await()
            return Response.error(
                401,
                """{"timestamp":"2026-08-24T00:00:00Z","status":401,"code":"AUTH_INVALID_CREDENTIALS","error":"Unauthorized","message":"account does not exist: $TEST_IDENTIFIER","fieldErrors":[]}""".toErrorResponseBody(),
            )
        }
    }

    private companion object {
        const val TEST_IDENTIFIER = "enumeration-target@example.invalid"
        const val TEST_EMAIL = "task16-verified@example.invalid"
        const val TEST_PASSWORD = "task16-password-marker"
        const val USER_ID = "00000000-0000-4000-8000-000000000282"
        const val SESSION_ID = "00000000-0000-4000-8000-000000000283"
    }
}

private fun String.toErrorResponseBody() = toResponseBody("application/json".toMediaType())
