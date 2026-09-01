package com.example.account_book.ui.account

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import com.example.account_book.auth.LocalAccountRisk
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class LogoutAndDeletionUiTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun ordinaryLogoutHasOnlyTheProductTitleExplanationAndTwoActions() {
        val actions = mutableListOf<String>()
        compose.setContent {
            MaterialTheme {
                LogoutDialog(
                    online = true,
                    risk = LocalAccountRisk(0, 0, 0, false),
                    submitting = false,
                    onCurrentDeviceLogout = { actions += "logout" },
                    onAllDevicesLogout = { actions += "unexpected-all" },
                    onLock = { actions += "unexpected-lock" },
                    onLocalOnlyLogout = { actions += "unexpected-local" },
                    onDismiss = { actions += "cancel" },
                    simple = true,
                )
            }
        }
        compose.onAllNodesWithText("退出登录", substring = false).assertCountEquals(2)
        compose.onNodeWithText("退出后，下次使用需要重新登录。").assertIsDisplayed()
        compose.onNodeWithText("取消").assertIsDisplayed()
        compose.onAllNodesWithText("退出所有设备").assertCountEquals(0)
    }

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
        compose.onNodeWithText("尚未上传的数据会永久丢失。", substring = true)
            .assertIsDisplayed()
        compose.onNodeWithText("不删除云端已同步数据", substring = true).assertIsDisplayed()
        compose.onNodeWithText("不影响其他账号的数据", substring = true).assertIsDisplayed()
    }
}
