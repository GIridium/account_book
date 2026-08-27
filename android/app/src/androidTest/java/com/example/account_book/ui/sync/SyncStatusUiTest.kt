package com.example.account_book.ui.sync

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.runtime.mutableStateOf
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.account_book.data.user.SyncEntityType
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class SyncStatusUiTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun idleHasNoPermanentOnlineMessageAndOfflineHasTextSemantics() {
        val state = mutableStateOf<SyncUiState>(SyncUiState.Idle)
        compose.setContent { SyncStatusHost(state.value) {} }
        compose.onAllNodesWithText("已联网").assertCountEquals(0)
        compose.onAllNodesWithText("同步状态").assertCountEquals(0)

        compose.runOnIdle { state.value = SyncUiState.Offline }
        compose.onNodeWithText("离线使用，个人账本变更将在联网后同步").assertIsDisplayed()
    }

    @Test
    fun realStatesUseAccessibleTextAndConflictOffersEntry() {
        val state = mutableStateOf<SyncUiState>(SyncUiState.Syncing)
        compose.setContent { SyncStatusHost(state.value) {} }
        compose.onNodeWithText("正在同步个人账本").assertIsDisplayed()
        compose.runOnIdle { state.value = SyncUiState.PartialFailure }
        compose.onNodeWithText("部分内容同步失败，已成功的内容仍然保留").assertIsDisplayed()
        compose.runOnIdle { state.value = SyncUiState.Conflict(2) }
        compose.onNodeWithText("有 2 项修改需要处理").assertIsDisplayed()
        compose.onNodeWithText("查看冲突").assertIsDisplayed()
    }

    @Test
    fun offlineConflictKeepsServerActionsDisabledAndDeferralAvailable() {
        val item = com.example.account_book.sync.ConflictListItem(
            conflictId = UUID.fromString("00000000-0000-0000-0000-000000000001"),
            entityType = SyncEntityType.TRANSACTION,
            localSummary = "Transaction 待处理修改",
            createdAt = 1L,
        )
        compose.setContent {
            ConflictDetailScreen(item, online = false, submitting = false, notice = null, onResolve = {}, onBack = {})
        }

        compose.onNodeWithText("需要联网后才能选择服务器状态").assertIsDisplayed()
        compose.onNodeWithText("保留本地修改并重试").assertIsNotEnabled()
        compose.onNodeWithText("采用服务器版本").assertIsNotEnabled()
        compose.onNodeWithText("暂不处理").assertIsDisplayed()
    }

    @Test
    fun persistedFailureRemainsVisibleWhenIssueScreenIsRecreated() {
        val failure = com.example.account_book.sync.PersistentFailureListItem(
            operationId = UUID.fromString("00000000-0000-0000-0000-000000000002"),
            entityType = SyncEntityType.TRANSACTION,
            retryable = true,
        )
        compose.setContent {
            ConflictListScreen(
                items = emptyList(),
                failures = listOf(failure),
                notice = null,
                onSelect = {},
                onBack = {},
            )
        }

        compose.onNodeWithText("账目 同步失败，将稍后重试").assertIsDisplayed()
    }
}
