package com.example.account_book.acceptance

import android.util.Log
import android.view.WindowManager
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.account_book.MainActivity
import com.example.account_book.ui.auth.AuthTestTags
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

@RunWith(AndroidJUnit4::class)
class RealAppDualDeviceSyncAcceptanceTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun deviceAUsesTheRealAppForCreateEditOfflineRecoveryAndDelete() {
        keepScreenAwake()
        val arguments = arguments()
        registerAndVerify(arguments)
        awaitBusiness()

        createTransaction(createdRemark(arguments.runId), "1.00")
        assertTransactionVisible(createdRemark(arguments.runId))
        coordinate(arguments, "a-created-local", "POST")
        coordinate(arguments, "host-created-confirmed", "GET")
        coordinate(arguments, "b-created-seen", "GET")

        editTransaction(createdRemark(arguments.runId), onlineRemark(arguments.runId), "2.00")
        assertTransactionVisible(onlineRemark(arguments.runId))
        coordinate(arguments, "a-online-local", "POST")
        coordinate(arguments, "host-online-confirmed", "GET")
        coordinate(arguments, "b-online-seen", "GET")

        runOfflineRecoveryAndDeleteOnDeviceA(arguments)
    }

    @Test
    fun deviceAResumesTheRealAppFromConfirmedOnlineEdit() {
        keepScreenAwake()
        val arguments = arguments()
        awaitBusiness()
        assertTransactionVisible(onlineRemark(arguments.runId))
        runOfflineRecoveryAndDeleteOnDeviceA(arguments)
    }

    private fun runOfflineRecoveryAndDeleteOnDeviceA(arguments: Arguments) {
        coordinate(arguments, "a-ready-offline", "POST")
        compose.onNode(hasText("首页") and androidx.compose.ui.test.hasClickAction()).performClick()
        awaitText(OFFLINE_TEXT, 30_000L)
        editTransaction(onlineRemark(arguments.runId), offlineRemark(arguments.runId), "3.00")
        assertTransactionVisible(offlineRemark(arguments.runId))
        compose.onNode(hasText("首页") and androidx.compose.ui.test.hasClickAction()).performClick()
        awaitText(OFFLINE_TEXT)
        assertTrue(hasTextNow(OFFLINE_TEXT))
        Log.i(LOG_TAG, "OFFLINE_LOCAL_SAVED runId=${arguments.runId}")

        compose.waitUntil(60_000L) { !hasTextNow(OFFLINE_TEXT) }
        coordinate(arguments, "a-offline-online", "POST")
        coordinate(arguments, "host-offline-confirmed", "GET")
        assertTransactionVisible(offlineRemark(arguments.runId))
        coordinate(arguments, "b-offline-seen", "GET")

        deleteTransaction(offlineRemark(arguments.runId))
        assertTransactionAbsent(offlineRemark(arguments.runId))
        coordinate(arguments, "a-delete-local", "POST")
        coordinate(arguments, "host-delete-confirmed", "GET")
        coordinate(arguments, "b-deleted-seen", "GET")

        performForegroundSync()
        assertTransactionAbsent(offlineRemark(arguments.runId))
        coordinate(arguments, "a-final", "POST")
        coordinate(arguments, "b-final", "GET")
    }

    @Test
    fun deviceBUsesTheRealAppLoginAndForegroundSyncForEveryRemoteChange() {
        keepScreenAwake()
        val arguments = arguments()
        coordinate(arguments, "host-created-confirmed", "GET")
        login(arguments)
        awaitBusiness()
        assertTransactionVisible(createdRemark(arguments.runId))
        coordinate(arguments, "b-created-seen", "POST")

        coordinate(arguments, "host-online-confirmed", "GET")
        assertTransactionVisible(createdRemark(arguments.runId))
        performForegroundSync()
        assertTransactionVisible(onlineRemark(arguments.runId))
        coordinate(arguments, "b-online-seen", "POST")

        observeOfflineRecoveryAndDeleteOnDeviceB(arguments)
    }

    @Test
    fun deviceBResumesTheRealAppFromConfirmedOnlineEdit() {
        keepScreenAwake()
        val arguments = arguments()
        awaitBusiness()
        assertTransactionVisible(onlineRemark(arguments.runId))
        observeOfflineRecoveryAndDeleteOnDeviceB(arguments)
    }

    private fun observeOfflineRecoveryAndDeleteOnDeviceB(arguments: Arguments) {
        coordinate(arguments, "host-offline-confirmed", "GET")
        assertTransactionVisible(onlineRemark(arguments.runId))
        performForegroundSync()
        assertTransactionVisible(offlineRemark(arguments.runId))
        coordinate(arguments, "b-offline-seen", "POST")

        coordinate(arguments, "host-delete-confirmed", "GET")
        assertTransactionVisible(offlineRemark(arguments.runId))
        performForegroundSync()
        assertTransactionAbsent(offlineRemark(arguments.runId))
        coordinate(arguments, "b-deleted-seen", "POST")

        coordinate(arguments, "a-final", "GET")
        performForegroundSync()
        assertTransactionAbsent(offlineRemark(arguments.runId))
        coordinate(arguments, "b-final", "POST")
    }

    private fun keepScreenAwake() {
        compose.activityRule.scenario.onActivity { activity ->
            activity.setTurnScreenOn(true)
            activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private fun registerAndVerify(arguments: Arguments) {
        awaitText("创建账号")
        compose.onNodeWithText("创建账号").performClick()
        awaitText("注册账号")
        compose.onNodeWithTag(AuthTestTags.REGISTER_USERNAME)
            .performTextReplacement("sync${arguments.runId}")
        compose.onNodeWithTag(AuthTestTags.REGISTER_EMAIL)
            .performTextReplacement(email(arguments.runId))
        compose.onNodeWithTag(AuthTestTags.REGISTER_PASSWORD)
            .performTextReplacement(password(arguments.runId))
        compose.onAllNodesWithText("注册账号", substring = false)[1].performClick()
        awaitText("验证邮箱")
        val code = requestText(arguments.fixtureOrigin, "verification/${arguments.runId}", "GET", 20_000)
        assertTrue(CODE.matches(code))
        compose.onNodeWithTag(AuthTestTags.VERIFICATION_CODE).performTextReplacement(code)
        compose.onNodeWithText("完成验证").performClick()
    }

    private fun login(arguments: Arguments) {
        awaitText("创建账号")
        compose.onNodeWithTag(AuthTestTags.LOGIN_IDENTIFIER)
            .performTextReplacement(email(arguments.runId))
        compose.onNodeWithTag(AuthTestTags.LOGIN_PASSWORD)
            .performTextReplacement(password(arguments.runId))
        compose.onAllNodesWithText("登录", substring = false)[1].performClick()
    }

    private fun createTransaction(remark: String, amount: String) {
        openTransactions()
        awaitText("新增账目")
        compose.waitUntil(40_000L) {
            runCatching { compose.onNodeWithText("新增账目").assertIsEnabled() }.isSuccess
        }
        compose.onNodeWithText("新增账目").performClick()
        replaceField("金额", amount)
        replaceField("备注", remark)
        compose.onNodeWithText("保存").performClick()
        awaitText(remark)
    }

    private fun editTransaction(currentRemark: String, updatedRemark: String, amount: String) {
        openTransactions()
        awaitText(currentRemark)
        compose.onNodeWithText("编辑").performClick()
        awaitText("编辑账目")
        replaceField("金额", amount)
        replaceField("备注", updatedRemark)
        compose.onNodeWithText("保存").performClick()
        awaitText(updatedRemark)
    }

    private fun deleteTransaction(remark: String) {
        openTransactions()
        awaitText(remark)
        compose.onNodeWithText("删除").performClick()
        compose.waitUntil(10_000L) { !hasTextNow(remark) }
    }

    private fun awaitBusiness() {
        awaitText("账目", 40_000L)
        compose.waitUntil(40_000L) { hasTextNow("新增账目") || hasTextNow("首页") }
    }

    private fun openTransactions() {
        if (!hasTextNow("新增账目")) {
            compose.onNodeWithText("账目").performClick()
        }
        awaitText("新增账目")
    }

    private fun performForegroundSync() {
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
    }

    private fun assertTransactionVisible(remark: String) {
        openTransactions()
        awaitText(remark, 40_000L)
        assertTrue(hasTextNow(remark))
    }

    private fun assertTransactionAbsent(remark: String) {
        openTransactions()
        compose.waitUntil(10_000L) { !hasTextNow(remark) }
        assertFalse(hasTextNow(remark))
    }

    private fun replaceField(label: String, value: String) {
        compose.onNode(hasSetTextAction() and hasText(label)).performTextReplacement(value)
    }

    private fun awaitText(text: String, timeoutMillis: Long = 20_000L) {
        compose.waitUntil(timeoutMillis) { hasTextNow(text) }
    }

    private fun hasTextNow(text: String): Boolean = runCatching {
        compose.onAllNodesWithText(text, substring = false).fetchSemanticsNodes().isNotEmpty()
    }.getOrDefault(false)

    private fun coordinate(arguments: Arguments, action: String, method: String) {
        assertEquals(
            "",
            requestText(arguments.fixtureOrigin, "sync/$action/${arguments.runId}", method, 150_000),
        )
    }

    private fun requestText(origin: String, path: String, method: String, readTimeout: Int): String {
        val connection = URL("${origin.trimEnd('/')}/$path").openConnection() as HttpURLConnection
        return try {
            connection.connectTimeout = 5_000
            connection.readTimeout = readTimeout
            connection.requestMethod = method
            if (method == "POST") {
                connection.doOutput = true
                connection.setFixedLengthStreamingMode(0)
                connection.outputStream.use { }
            }
            assertTrue(connection.responseCode in 200..299)
            connection.inputStream.bufferedReader(Charsets.US_ASCII).use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    private fun arguments(): Arguments {
        val arguments = InstrumentationRegistry.getArguments()
        val runId = requireNotNull(arguments.getString("syncRunId"))
        val fixtureOrigin = requireNotNull(arguments.getString("syncFixtureOrigin"))
        require(RUN_ID.matches(runId))
        return Arguments(runId, fixtureOrigin)
    }

    private fun email(runId: String) = "task25-$runId@example.com"

    private fun password(runId: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest("$runId:bug10".toByteArray())
        return "B10!" + digest.take(12).joinToString("") { byte -> "%02x".format(byte) }
    }

    private fun createdRemark(runId: String) = "sync-$runId-created"
    private fun onlineRemark(runId: String) = "sync-$runId-online"
    private fun offlineRemark(runId: String) = "sync-$runId-offline"

    private data class Arguments(val runId: String, val fixtureOrigin: String)

    private companion object {
        const val LOG_TAG = "AccountBookSyncE2E"
        const val OFFLINE_TEXT = "当前离线，数据已保存在本机，联网后将自动更新。"
        val RUN_ID = Regex("[0-9a-f]{20}")
        val CODE = Regex("[0-9]{6}")
    }
}
