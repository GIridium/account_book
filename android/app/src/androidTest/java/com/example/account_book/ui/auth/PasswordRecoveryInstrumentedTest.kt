package com.example.account_book.ui.auth

import androidx.compose.ui.test.assertCountEquals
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
    }
}
