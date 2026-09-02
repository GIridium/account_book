package com.example.account_book.ui.auth

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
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
        composeRule.onNodeWithText("账号或密码错误。").assertIsDisplayed()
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
    fun accountActionWithoutProductionCoordinatorFailsClosed() {
        val fixture = AuthUiFixture(initialState = com.example.account_book.auth.Authenticated)
        setRoot(fixture.viewModel)

        fixture.viewModel.onlineLogout()
        composeRule.waitUntil { !fixture.viewModel.uiState.value.isSubmitting }
        assertEquals(0, fixture.protectedApi.logoutCalls)
        assertEquals(com.example.account_book.auth.Authenticated, fixture.machine.state.value)
        composeRule.onNodeWithText("服务暂时不可用，请稍后重试。").assertIsDisplayed()
    }

    @Test
    fun invalidAccessOrRefreshTokenNeverWritesCredentialCompletesAuthenticationOrOpensDatabase() {
        invalidTokens().forEach { invalid ->
            assertInvalidTokenResponse(accessToken = invalid, refreshToken = VALID_REFRESH_TOKEN)
            assertInvalidTokenResponse(accessToken = VALID_ACCESS_TOKEN, refreshToken = invalid)
        }
    }

    @Test
    fun validJwtAndOpaqueRefreshTokenReachTheExactOwnerGate() {
        val fixture = AuthUiFixture()
        fixture.api.loginResponse = Response.success(
            validAuthResponse(
                accessToken = "header.payload.signature",
                refreshToken = VALID_REFRESH_TOKEN,
            ),
        )

        fixture.viewModel.login(TEST_IDENTIFIER, TEST_PASSWORD)
        composeRule.waitUntil { fixture.api.loginCalls == 1 && !fixture.viewModel.uiState.value.isSubmitting }

        assertEquals(1, fixture.credentials.saveCalls)
        assertEquals(1, fixture.machine.beginAuthenticationCalls)
        assertEquals(1, fixture.machine.completeAuthenticationCalls)
        assertEquals(1, fixture.machine.databaseOpenCalls)
        assertEquals(USER_ID, fixture.machine.completedOwner)
    }

    @Test
    fun unknownAccountAndWrongPasswordResponsesHaveExactlyTheSameUserPresentation() {
        val notices = listOf("account does not exist", "password did not match").map { internalMessage ->
            val fixture = AuthUiFixture()
            fixture.api.loginResponse = Response.error(
                401,
                """{"message":"$internalMessage"}""".toErrorResponseBody(),
            )
            fixture.viewModel.login(TEST_IDENTIFIER, TEST_PASSWORD)
            composeRule.waitUntil { fixture.api.loginCalls == 1 && !fixture.viewModel.uiState.value.isSubmitting }
            fixture.viewModel.uiState.value.notice
        }

        assertEquals(listOf("账号或密码错误。", "账号或密码错误。"), notices)
    }

    @Test
    fun registrationConflictAndRequestFailuresStayPageLevelAndNeverBecomePasswordErrors() {
        val fixture = AuthUiFixture(initialState = com.example.account_book.auth.Registering)
        fixture.api.registerResponse = Response.error(
            409,
            """{"message":"email already exists"}""".toErrorResponseBody(),
        )
        setRoot(fixture.viewModel)
        fixture.viewModel.register("safe-user", "safe@example.invalid", "1234567890", null)
        composeRule.waitUntil { fixture.api.registerCalls == 1 && !fixture.viewModel.uiState.value.isSubmitting }

        composeRule.onNodeWithText("当前信息无法使用，请检查后重试。").assertIsDisplayed()
        composeRule.onAllNodesWithText("email already exists", substring = true).assertCountEquals(0)
        composeRule.onAllNodesWithText("密码至少需要", substring = true).assertCountEquals(0)
        composeRule.onNodeWithTag(AuthTestTags.REGISTER_PASSWORD).assert(
            SemanticsMatcher.keyNotDefined(SemanticsProperties.Error),
        )

        fixture.api.registerResponse = Response.error(503, "{}".toErrorResponseBody())
        fixture.viewModel.register("safe-user", "safe@example.invalid", "1234567890", null)
        composeRule.waitUntil { fixture.api.registerCalls == 2 && !fixture.viewModel.uiState.value.isSubmitting }
        assertEquals(
            "注册结果暂无法确认；如账号符合条件，验证邮件将会发送。",
            fixture.viewModel.uiState.value.notice,
        )
        composeRule.onAllNodesWithText("密码不能超过", substring = true).assertCountEquals(0)
    }

    @Test
    fun loginRateLimitAndServerFailureRemainRequestLevelMessages() {
        val fixture = AuthUiFixture()
        setRoot(fixture.viewModel)

        fixture.api.loginResponse = Response.error(429, "{}".toErrorResponseBody())
        fixture.viewModel.login(TEST_IDENTIFIER, TEST_PASSWORD)
        composeRule.waitUntil { fixture.api.loginCalls == 1 && !fixture.viewModel.uiState.value.isSubmitting }
        composeRule.onNodeWithText("操作过于频繁，请稍后重试。").assertIsDisplayed()
        composeRule.onAllNodesWithText("请输入密码。", substring = false).assertCountEquals(0)

        fixture.api.loginResponse = Response.error(503, "{}".toErrorResponseBody())
        fixture.viewModel.login(TEST_IDENTIFIER, TEST_PASSWORD)
        composeRule.waitUntil { fixture.api.loginCalls == 2 && !fixture.viewModel.uiState.value.isSubmitting }
        composeRule.onNodeWithText("服务暂时不可用，请稍后重试。").assertIsDisplayed()
        composeRule.onAllNodesWithText("密码至少需要", substring = true).assertCountEquals(0)
    }

    private fun assertInvalidTokenResponse(accessToken: String, refreshToken: String) {
        val fixture = AuthUiFixture()
        fixture.api.loginResponse = Response.success(
            validAuthResponse(accessToken = accessToken, refreshToken = refreshToken),
        )

        fixture.viewModel.login(TEST_IDENTIFIER, TEST_PASSWORD)
        composeRule.waitUntil { fixture.api.loginCalls == 1 && !fixture.viewModel.uiState.value.isSubmitting }

        assertEquals(0, fixture.credentials.saveCalls)
        assertEquals(0, fixture.machine.beginAuthenticationCalls)
        assertEquals(0, fixture.machine.completeAuthenticationCalls)
        assertEquals(0, fixture.machine.databaseOpenCalls)
        assertEquals(com.example.account_book.auth.SignedOut, fixture.machine.state.value)
        assertEquals("服务响应无法验证，请稍后重试。", fixture.viewModel.uiState.value.notice)
    }

    private fun setRoot(viewModel: AuthViewModel) {
        composeRule.setContent {
            AccountBookTheme(dynamicColor = false) { AuthStateRoot(viewModel) }
        }
    }

    private fun validAuthResponse(
        accessToken: String = VALID_ACCESS_TOKEN,
        refreshToken: String = VALID_REFRESH_TOKEN,
    ) = AuthTokenResponseDto(
        tokenType = "Bearer",
        accessToken = accessToken,
        accessTokenExpiresInSeconds = 900,
        refreshToken = refreshToken,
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

    private fun invalidTokens(): List<String> = listOf(
        "",
        "   ",
        " token",
        "token ",
        "to ken",
        "to\u0001ken",
        "to\r\nken",
        "Bearer token",
        "bEaReR token",
        "é".repeat(com.example.account_book.auth.AccessSession.MAX_TOKEN_BYTES / 2 + 1),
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
        const val USER_ID = "2561601"
        const val SESSION_ID = "00000000-0000-4000-8000-000000000283"
        const val VALID_ACCESS_TOKEN = "task16-access-marker"
        const val VALID_REFRESH_TOKEN = "task16-refresh-marker"
    }
}

private fun String.toErrorResponseBody() = toResponseBody("application/json".toMediaType())
