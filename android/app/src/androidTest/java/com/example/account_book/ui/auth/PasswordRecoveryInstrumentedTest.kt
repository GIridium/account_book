package com.example.account_book.ui.auth

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.account_book.ui.theme.AccountBookTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.ResponseBody.Companion.toResponseBody
import retrofit2.Response
import java.io.IOException

@RunWith(AndroidJUnit4::class)
class PasswordRecoveryInstrumentedTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun invalidCodeAndPasswordFieldsNeverPublishAResetRequest() {
        var resetCalls = 0
        composeRule.setContent {
            AccountBookTheme(dynamicColor = false) {
                PasswordRecoveryScreen("", null, false, 0, {}, { _, _, _ -> resetCalls += 1 }, {})
            }
        }
        composeRule.onNodeWithTag(AuthTestTags.RECOVERY_EMAIL).performTextInput("recover@example.invalid")
        composeRule.onNodeWithTag(AuthTestTags.RECOVERY_CODE).performTextInput("１２３４５６")
        composeRule.onNodeWithTag(AuthTestTags.RECOVERY_PASSWORD).performTextInput("123456789")
        composeRule.onNodeWithTag(AuthTestTags.RECOVERY_CONFIRMATION).performTextInput("different")
        composeRule.onNodeWithText("重置密码").performClick()

        composeRule.onNodeWithText("请输入6位数字验证码。").assertIsDisplayed()
        composeRule.onNodeWithText("密码至少需要10个字符。").assertIsDisplayed()
        composeRule.onNodeWithText("两次输入的密码不一致。").assertIsDisplayed()
        assertEquals(0, resetCalls)
    }

    @Test
    fun acceptedForgotPasswordRequestStaysOnOnePageAndStartsTheResendGate() {
        val fixture = AuthUiFixture()
        composeRule.setContent {
            AccountBookTheme(dynamicColor = false) { AuthStateRoot(fixture.viewModel) }
        }
        composeRule.onNodeWithText("忘记密码").performClick()
        composeRule.onNodeWithTag(AuthTestTags.RECOVERY_EMAIL).performTextInput("recover@example.invalid")
        composeRule.onNodeWithText("发送验证码").performClick()
        composeRule.waitUntil { fixture.api.forgotCalls == 1 && !fixture.viewModel.uiState.value.isSubmitting }

        composeRule.onNodeWithText("找回密码").assertIsDisplayed()
        composeRule.onAllNodesWithText("秒后重试", substring = true).assertCountEquals(1)
        composeRule.onAllNodesWithText("已有重置验证码", substring = true).assertCountEquals(0)

        fixture.viewModel.forgotPassword("recover@example.invalid")
        composeRule.waitUntil { !fixture.viewModel.uiState.value.isSubmitting }
        assertEquals(1, fixture.api.forgotCalls)
    }

    @Test
    fun emptyConfirmationHasFieldSemanticsAndNeverPublishesAResetRequest() {
        var resetCalls = 0
        composeRule.setContent {
            AccountBookTheme(dynamicColor = false) {
                PasswordRecoveryScreen("", null, false, 0, {}, { _, _, _ -> resetCalls += 1 }, {})
            }
        }
        composeRule.onNodeWithTag(AuthTestTags.RECOVERY_EMAIL).performTextInput("recover@example.invalid")
        composeRule.onNodeWithTag(AuthTestTags.RECOVERY_CODE).performTextInput("123456")
        composeRule.onNodeWithTag(AuthTestTags.RECOVERY_PASSWORD).performTextInput("1234567890")
        composeRule.onNodeWithText("重置密码").performClick()

        composeRule.onNodeWithText("请再次输入密码。").assertIsDisplayed()
        composeRule.onNodeWithTag(AuthTestTags.RECOVERY_CONFIRMATION).assert(
            SemanticsMatcher.expectValue(SemanticsProperties.Error, "请再次输入密码。"),
        )
        assertEquals(0, resetCalls)
    }

    @Test
    fun validCodeRejectedByServerUsesOnlyTheUnifiedChallengeMessage() {
        val fixture = AuthUiFixture()
        fixture.api.resetResponse = Response.error(
            400,
            """{"message":"challenge consumed for known account"}""".toResponseBody("application/json".toMediaType()),
        )
        composeRule.setContent {
            AccountBookTheme(dynamicColor = false) { AuthStateRoot(fixture.viewModel) }
        }
        composeRule.onNodeWithText("忘记密码").performClick()
        composeRule.onNodeWithTag(AuthTestTags.RECOVERY_EMAIL).performTextInput("recover@example.invalid")
        composeRule.onNodeWithTag(AuthTestTags.RECOVERY_CODE).performTextInput("123456")
        composeRule.onNodeWithTag(AuthTestTags.RECOVERY_PASSWORD).performTextInput("1234567890")
        composeRule.onNodeWithTag(AuthTestTags.RECOVERY_CONFIRMATION).performTextInput("1234567890")
        composeRule.onNodeWithText("重置密码").performClick()
        composeRule.waitUntil { fixture.api.resetCalls == 1 && !fixture.viewModel.uiState.value.isSubmitting }

        composeRule.onNodeWithText("验证码错误或已过期，请重新获取。").assertIsDisplayed()
        composeRule.onAllNodesWithText("challenge consumed", substring = true).assertCountEquals(0)
    }

    @Test
    fun legalRetryAfterUsesServerCountdownAndSuppressesAdditionalRequests() {
        val fixture = AuthUiFixture()
        fixture.api.forgotResponse = retryAfterResponse("121")
        composeRule.setContent {
            AccountBookTheme(dynamicColor = false) { AuthStateRoot(fixture.viewModel) }
        }
        composeRule.onNodeWithText("忘记密码").performClick()
        composeRule.onNodeWithTag(AuthTestTags.RECOVERY_EMAIL).performTextInput("recover@example.invalid")
        composeRule.onNodeWithText("发送验证码").performClick()
        composeRule.waitUntil { fixture.api.forgotCalls == 1 && !fixture.viewModel.uiState.value.isSubmitting }

        composeRule.onNodeWithText("请求次数较多，请在 2 分 1 秒后重试。").assertIsDisplayed()
        composeRule.onNodeWithText("121秒后重试").assertIsNotEnabled()
        fixture.viewModel.forgotPassword("recover@example.invalid")
        composeRule.waitUntil { !fixture.viewModel.uiState.value.isSubmitting }
        assertEquals(1, fixture.api.forgotCalls)
    }

    @Test
    fun serverAndTransportFailuresStayPageLevelAndNeverStartAResendGate() {
        val serverFailure = AuthUiFixture().also { fixture ->
            fixture.api.forgotResponse = Response.error(
                503,
                """{"message":"known-account-only"}""".toResponseBody("application/json".toMediaType()),
            )
        }
        serverFailure.viewModel.forgotPassword("recover@example.invalid")
        composeRule.waitUntil { serverFailure.api.forgotCalls == 1 && !serverFailure.viewModel.uiState.value.isSubmitting }
        assertEquals("服务暂时不可用，请稍后重试。", serverFailure.viewModel.uiState.value.notice)
        assertEquals(0, serverFailure.viewModel.uiState.value.recoveryWaitSeconds)

        val transportFailure = AuthUiFixture(api = ThrowingForgotPasswordApi())
        transportFailure.viewModel.forgotPassword("recover@example.invalid")
        composeRule.waitUntil { transportFailure.api.forgotCalls == 1 && !transportFailure.viewModel.uiState.value.isSubmitting }
        assertEquals("服务暂时不可用，请稍后重试。", transportFailure.viewModel.uiState.value.notice)
        assertEquals(0, transportFailure.viewModel.uiState.value.recoveryWaitSeconds)
    }

    private fun retryAfterResponse(value: String): Response<com.example.account_book.network.model.v5.GenericAcceptedResponseDto> {
        val raw = okhttp3.Response.Builder()
            .request(Request.Builder().url("https://approved.invalid/api/auth/forgot-password").build())
            .protocol(Protocol.HTTP_1_1)
            .code(429)
            .message("Too Many Requests")
            .header("Retry-After", value)
            .build()
        return Response.error("{}".toResponseBody("application/json".toMediaType()), raw)
    }

    private class ThrowingForgotPasswordApi : FakePublicAuthApi() {
        override suspend fun forgotPassword(request: com.example.account_book.network.model.v5.ForgotPasswordRequestDto): Response<com.example.account_book.network.model.v5.GenericAcceptedResponseDto> {
            forgotCalls += 1
            throw IOException("controlled transport failure")
        }
    }
}
