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
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.account_book.ui.theme.AccountBookTheme
import java.text.Normalizer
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
        val twoCodePointUsername = "\uD83D\uDE00a"
        val paddedShortUsername = " a "
        val fiftyOneCodePointUsername = "\uD83D\uDE00".repeat(51)
        val nfkcThreeCodePointUsername = "\uFB03"
        val normalizedPaddedShort = Normalizer.normalize(paddedShortUsername, Normalizer.Form.NFKC).trim()
        val normalizedLigature = Normalizer.normalize(nfkcThreeCodePointUsername, Normalizer.Form.NFKC)
        assertEquals(2, twoCodePointUsername.codePointCount(0, twoCodePointUsername.length))
        assertEquals(1, normalizedPaddedShort.codePointCount(0, normalizedPaddedShort.length))
        assertEquals(51, fiftyOneCodePointUsername.codePointCount(0, fiftyOneCodePointUsername.length))
        assertEquals(3, normalizedLigature.codePointCount(0, normalizedLigature.length))
        composeRule.setContent {
            AccountBookTheme(dynamicColor = false) {
                RegisterScreen(null, false, { _, _, _, _ -> requests += 1 }, {})
            }
        }
        composeRule.onNodeWithTag(AuthTestTags.REGISTER_USERNAME).performTextInput(twoCodePointUsername)
        composeRule.onNodeWithTag(AuthTestTags.REGISTER_EMAIL).performTextInput("new@example.invalid")
        composeRule.onNodeWithTag(AuthTestTags.REGISTER_PASSWORD).performTextInput("1234567890")
        composeRule.onAllNodesWithText("注册账号", substring = false)[1].performClick()
        composeRule.onNodeWithText("用户名至少需要3个字符。").assertIsDisplayed()
        composeRule.onNodeWithTag(AuthTestTags.REGISTER_USERNAME).assert(
            SemanticsMatcher.expectValue(SemanticsProperties.Error, "用户名至少需要3个字符。"),
        )
        assertEquals(0, requests)

        composeRule.onNodeWithTag(AuthTestTags.REGISTER_USERNAME).performTextClearance()
        composeRule.onNodeWithTag(AuthTestTags.REGISTER_USERNAME).performTextInput(paddedShortUsername)
        composeRule.onAllNodesWithText("注册账号", substring = false)[1].performClick()
        composeRule.onNodeWithText("用户名至少需要3个字符。").assertIsDisplayed()
        composeRule.onNodeWithTag(AuthTestTags.REGISTER_USERNAME).assert(
            SemanticsMatcher.expectValue(SemanticsProperties.Error, "用户名至少需要3个字符。"),
        )
        assertEquals(0, requests)

        composeRule.onNodeWithTag(AuthTestTags.REGISTER_USERNAME).performTextClearance()
        composeRule.onNodeWithTag(AuthTestTags.REGISTER_USERNAME).performTextInput(fiftyOneCodePointUsername)
        composeRule.onAllNodesWithText("注册账号", substring = false)[1].performClick()
        composeRule.onNodeWithText("用户名不能超过50个字符。").assertIsDisplayed()
        composeRule.onNodeWithTag(AuthTestTags.REGISTER_USERNAME).assert(
            SemanticsMatcher.expectValue(SemanticsProperties.Error, "用户名不能超过50个字符。"),
        )
        assertEquals(0, requests)

        composeRule.onNodeWithTag(AuthTestTags.REGISTER_USERNAME).performTextClearance()
        composeRule.onNodeWithTag(AuthTestTags.REGISTER_USERNAME).performTextInput(nfkcThreeCodePointUsername)
        composeRule.onAllNodesWithText("用户名不能超过50个字符。").assertCountEquals(0)
        composeRule.onAllNodesWithText("注册账号", substring = false)[1].performClick()
        assertEquals(1, requests)
    }
}
