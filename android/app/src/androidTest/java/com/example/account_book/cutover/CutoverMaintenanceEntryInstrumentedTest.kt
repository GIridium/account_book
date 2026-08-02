package com.example.account_book.cutover

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.account_book.MainActivity
import com.example.account_book.ui.maintenance.MAINTENANCE_MESSAGE
import com.example.account_book.ui.maintenance.MAINTENANCE_TITLE
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CutoverMaintenanceEntryInstrumentedTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun cutoverEntryShowsOnlyTheStaticMaintenanceSurface() {
        assertEquals(CUTOVER_PACKAGE, InstrumentationRegistry.getInstrumentation().targetContext.packageName)
        composeRule.onNodeWithText(MAINTENANCE_TITLE).assertIsDisplayed()
        composeRule.onNodeWithText(MAINTENANCE_MESSAGE).assertIsDisplayed()
        listOf("首页", "账本", "AI", "我的", "记账").forEach { businessText ->
            composeRule.onAllNodesWithText(businessText).assertCountEquals(0)
        }
        listOf("添加账本", "共享账本", "交易记录", "本月预算").forEach { businessText ->
            composeRule.onAllNodesWithText(businessText, substring = true).assertCountEquals(0)
        }
        composeRule.onAllNodes(hasClickAction()).assertCountEquals(0)
    }

    companion object {
        private const val CUTOVER_PACKAGE = "com.example.account_book.cutover"
    }
}
