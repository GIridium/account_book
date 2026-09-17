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

        compose.runOnIdle { state.value = SyncUiState.Success }
        compose.onAllNodesWithText("数据已更新").assertCountEquals(0)

        compose.runOnIdle { state.value = SyncUiState.Offline }
        compose.onNodeWithText("当前离线，数据已保存在本机，联网后将自动更新。").assertIsDisplayed()
    }

    @Test
    fun realStatesUseAccessibleTextAndConflictOffersEntry() {
        val state = mutableStateOf<SyncUiState>(SyncUiState.Syncing)
        compose.setContent { SyncStatusHost(state.value) {} }
        compose.onNodeWithText("正在更新数据").assertIsDisplayed()
        compose.runOnIdle { state.value = SyncUiState.PartialFailure(hasPersistentIssue = true) }
        compose.onNodeWithText("部分数据暂时无法更新").assertIsDisplayed()
        compose.runOnIdle { state.value = SyncUiState.Conflict(2) }
        compose.onNodeWithText("有 2 项需要处理").assertIsDisplayed()
        compose.onNodeWithText("查看详情").assertIsDisplayed()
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
            entityLocalId = "00000000-0000-0000-0000-000000000003",
            bookKey = "personal",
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

        compose.onNodeWithText("账目 更新失败，可以重试").assertIsDisplayed()
    }
}
