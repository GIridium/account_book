package com.example.account_book.ui.business

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.account_book.ui.theme.AccountBookTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ProductNavigationInstrumentedTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun productNavigationHasExactlyFourApprovedDestinations() {
        var selected = ProductDestination.HOME
        composeRule.setContent {
            AccountBookTheme(dynamicColor = false) {
                ProductNavigationBar(selected) { selected = it }
            }
        }
        listOf("首页", "账目", "预算", "我的").forEach {
            composeRule.onNodeWithText(it).assertIsDisplayed()
        }
        composeRule.onNodeWithText("我的").performClick()
        assertEquals(ProductDestination.PROFILE, selected)
        listOf("AI", "共享账本", "添加账本").forEach {
            composeRule.onAllNodesWithText(it, substring = true).assertCountEquals(0)
        }
    }
}
