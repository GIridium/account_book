package com.example.account_book.cutover

import android.net.TrafficStats
import android.os.ParcelFileDescriptor
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.account_book.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CutoverMaintenanceEntryInstrumentedTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test
    fun cutoverEntryShowsOnlyTheSignedOutAuthenticationSurface() {
        assertEquals(CUTOVER_PACKAGE, context.packageName)
        val installedPackages = drainShellCommand("pm list packages")
            .lineSequence()
            .map(String::trim)
            .toSet()
        assertTrue(installedPackages.contains("package:$STABLE_PACKAGE"))
        assertTrue(installedPackages.contains("package:$CUTOVER_PACKAGE"))

        composeRule.onAllNodesWithText("登录", substring = false).assertCountEquals(2)
        composeRule.onNodeWithText("创建账号").assertHasClickAction().performClick()
        composeRule.onAllNodesWithText("注册账号", substring = false).assertCountEquals(2)
        composeRule.onNodeWithText("返回登录").assertHasClickAction().performClick()
        composeRule.onNodeWithText("忘记密码").assertHasClickAction()

        FORBIDDEN_BUSINESS_TEXT.forEach { businessText ->
            composeRule.onAllNodesWithText(businessText, substring = true).assertCountEquals(0)
        }

        val databaseFilesBefore = context.databaseList().sorted()
        assertFalse(databaseFilesBefore.any { it.startsWith(PRODUCTION_USER_DATABASE_PREFIX) })
        assertFalse(databaseFilesBefore.any { it.startsWith(TEST_USER_DATABASE_PREFIX) })
        val uid = context.applicationInfo.uid
        val txBefore = TrafficStats.getUidTxBytes(uid)
        val rxBefore = TrafficStats.getUidRxBytes(uid)
        drainShellCommand("logcat -c")
        var pid = -1

        composeRule.activityRule.scenario.onActivity { pid = android.os.Process.myPid() }
        composeRule.activityRule.scenario.recreate()
        composeRule.waitForIdle()

        assertTrue(pid > 0)
        assertEquals(databaseFilesBefore, context.databaseList().sorted())
        val txAfter = TrafficStats.getUidTxBytes(uid)
        val rxAfter = TrafficStats.getUidRxBytes(uid)
        if (txBefore >= 0 && txAfter >= 0) assertEquals(txBefore, txAfter)
        if (rxBefore >= 0 && rxAfter >= 0) assertEquals(rxBefore, rxAfter)

        val logcat = drainShellCommand("logcat -d -v brief --pid=$pid")
        FORBIDDEN_RUNTIME_MARKERS.forEach { marker ->
            assertFalse("SignedOut entry crossed the authentication boundary", logcat.contains(marker, true))
        }
    }

    private fun drainShellCommand(command: String): String {
        val descriptor: ParcelFileDescriptor = instrumentation.uiAutomation.executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(descriptor).bufferedReader().use { it.readText() }
    }

    companion object {
        private const val STABLE_PACKAGE = "com.example.account_book"
        private const val CUTOVER_PACKAGE = "com.example.account_book.cutover"
        private const val PRODUCTION_USER_DATABASE_PREFIX = "account_book_secure_"
        private const val TEST_USER_DATABASE_PREFIX = "account_book_test_"
        private val FORBIDDEN_BUSINESS_TEXT = listOf(
            "首页",
            "账目",
            "账本管理",
            "预算",
            "AI",
            "共享账本",
            "添加账本",
            "Category",
            "Outbox",
            "Push",
            "Pull",
        )
        private val FORBIDDEN_RUNTIME_MARKERS = listOf(
            "NavHost",
            "TransactionRepository",
            "CategoryRepository",
            "RoomDatabase",
            "SQLite",
            "SQLCipher",
            "/api/auth/",
            "/api/categories",
            "Authorization:",
            "Bearer ",
            "refresh_token",
            "FATAL EXCEPTION",
        )
    }
}
