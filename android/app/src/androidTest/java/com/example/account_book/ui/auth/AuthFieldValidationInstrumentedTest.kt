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
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.account_book.ui.theme.AccountBookTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AuthFieldValidationInstrumentedTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun loginShowsFieldErrorsAndAllowsANonEmptyHistoricalShortPassword() {
        var requests = 0
        composeRule.setContent {
            AccountBookTheme(dynamicColor = false) {
                LoginScreen(null, false, { _, _ -> requests += 1 }, {}, {})
            }
        }

        composeRule.onAllNodesWithText("登录", substring = false)[1].performClick()
        composeRule.onNodeWithText("请输入邮箱或用户名。").assertIsDisplayed()
        composeRule.onNodeWithText("请输入密码。").assertIsDisplayed()
        composeRule.onNodeWithTag(AuthTestTags.LOGIN_IDENTIFIER).assert(
            SemanticsMatcher.expectValue(SemanticsProperties.Error, "请输入邮箱或用户名。"),
        )
        composeRule.onNodeWithTag(AuthTestTags.LOGIN_PASSWORD).assert(
            SemanticsMatcher.expectValue(SemanticsProperties.Error, "请输入密码。"),
        )
        assertEquals(0, requests)

        composeRule.onNodeWithTag(AuthTestTags.LOGIN_IDENTIFIER).performTextInput("legacy-user")
        composeRule.onNodeWithTag(AuthTestTags.LOGIN_PASSWORD).performTextInput("short")
        composeRule.onAllNodesWithText("登录", substring = false)[1].performClick()
        assertEquals(1, requests)
    }

    @Test
    fun registrationUsesCodePointBoundsAndClearsAnExpiredFieldError() {
        var requests = 0
        composeRule.setContent {
            AccountBookTheme(dynamicColor = false) {
                RegisterScreen(null, false, { _, _, _, _ -> requests += 1 }, {})
            }
        }
        composeRule.onNodeWithTag(AuthTestTags.REGISTER_USERNAME).performTextInput("new-user")
        composeRule.onNodeWithTag(AuthTestTags.REGISTER_EMAIL).performTextInput("new@example.invalid")
        composeRule.onNodeWithTag(AuthTestTags.REGISTER_PASSWORD).performTextInput("123456789")
        composeRule.onAllNodesWithText("注册账号", substring = false)[1].performClick()
        composeRule.onNodeWithText("密码至少需要10个字符。").assertIsDisplayed()
        assertEquals(0, requests)

        composeRule.onNodeWithTag(AuthTestTags.REGISTER_PASSWORD).performTextInput("0")
        composeRule.onAllNodesWithText("密码至少需要10个字符。").assertCountEquals(0)
        composeRule.onAllNodesWithText("注册账号", substring = false)[1].performClick()
        assertEquals(1, requests)
    }
}
