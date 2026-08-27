package com.example.account_book.ui.account

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.example.account_book.auth.LocalAccountRisk
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class LogoutAndDeletionUiTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun offlineDialogOffersExactlyLockLocalOnlyAndCancelWithWarning() {
        val actions = mutableListOf<String>()
        compose.setContent {
            MaterialTheme {
                LogoutDialog(
                    online = false,
                    risk = LocalAccountRisk(1, 1, 1, true),
                    submitting = false,
                    onCurrentDeviceLogout = { actions += "unexpected-current" },
                    onAllDevicesLogout = { actions += "unexpected-all" },
                    onLock = { actions += "lock" },
                    onLocalOnlyLogout = { actions += "local" },
                    onDismiss = { actions += "cancel" },
                )
            }
        }
        compose.onNodeWithText("锁定应用（推荐）").assertIsDisplayed().assertIsEnabled().performClick()
        assertEquals(listOf("lock"), actions)
        compose.onNodeWithText("仅从本机退出").assertIsDisplayed()
        compose.onNodeWithText("取消").assertIsDisplayed()
        compose.onNodeWithText("仅从本机退出不会撤销服务端 Session。").assertIsDisplayed()
    }

    @Test
    fun deletionRequiresSecondExplicitConfirmationAndStatesServerIsPreserved() {
        var continued = 0
        compose.setContent {
            MaterialTheme {
                LocalDataDeletionDialog(
                    risk = LocalAccountRisk(2, 0, 1, true),
                    finalConfirmation = false,
                    submitting = false,
                    onContinue = { continued += 1 },
                    onConfirm = { error("must not confirm on first step") },
                    onDismiss = {},
                )
            }
        }
        compose.onNodeWithText("继续").performClick()
        assertEquals(1, continued)
        compose.onNodeWithText("警告：本机存在或可能存在尚未同步的数据、持久失败或冲突；删除后这些本机内容无法恢复。", substring = true)
            .assertIsDisplayed()
        compose.onNodeWithText("服务端数据、账号和认证凭据不会删除。", substring = true).assertIsDisplayed()
    }
}
