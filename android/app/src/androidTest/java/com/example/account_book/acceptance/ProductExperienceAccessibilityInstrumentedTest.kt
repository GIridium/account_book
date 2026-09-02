package com.example.account_book.acceptance

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.account_book.ui.auth.AuthTestTags
import com.example.account_book.ui.auth.LoginScreen
import com.example.account_book.ui.business.ProductDestination
import com.example.account_book.ui.business.ProductNavigationBar
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ProductExperienceAccessibilityInstrumentedTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun fieldErrorsAreAttachedToTheirFieldsAndClearAfterValidEditing() {
        composeRule.setContent {
            MaterialTheme { LoginScreen(null, false, { _, _ -> }, {}, {}) }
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

        composeRule.onNodeWithTag(AuthTestTags.LOGIN_IDENTIFIER).performTextInput("legacy-user")
        composeRule.onNodeWithTag(AuthTestTags.LOGIN_PASSWORD).performTextInput("short")
        composeRule.onNodeWithTag(AuthTestTags.LOGIN_IDENTIFIER).assert(
            SemanticsMatcher.keyNotDefined(SemanticsProperties.Error),
        )
        composeRule.onNodeWithTag(AuthTestTags.LOGIN_PASSWORD).assert(
            SemanticsMatcher.keyNotDefined(SemanticsProperties.Error),
        )
    }

    @Test
    fun fourProductDestinationsAreReadableClickableAndMeetMinimumTargetSize() {
        composeRule.setContent {
            MaterialTheme { ProductNavigationBar(ProductDestination.HOME) {} }
        }
        val minimumPixels = 48f * InstrumentationRegistry.getInstrumentation()
            .targetContext.resources.displayMetrics.density

        listOf("首页", "账目", "预算", "我的").forEach { label ->
            val node = composeRule.onNodeWithText(label).assertIsDisplayed().assertHasClickAction()
                .fetchSemanticsNode()
            assertTrue("$label target is too narrow", node.boundsInRoot.width >= minimumPixels)
            assertTrue("$label target is too short", node.boundsInRoot.height >= minimumPixels)
        }
    }
}
