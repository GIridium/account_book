package com.example.account_book.ui.sync

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

@Composable
internal fun SyncStatusHost(state: SyncUiState, onOpenIssues: () -> Unit) {
    if (state === SyncUiState.Idle) return
    Column(
        Modifier.fillMaxWidth().padding(vertical = 8.dp).semantics {
            contentDescription = "同步状态"
        },
    ) {
        when (state) {
            SyncUiState.Idle -> Unit
            SyncUiState.Offline -> Text("离线使用，个人账本变更将在联网后同步")
            SyncUiState.Syncing -> { Text("正在同步个人账本"); LinearProgressIndicator(Modifier.fillMaxWidth()) }
            SyncUiState.Success -> Text("同步已完成")
            SyncUiState.PartialFailure -> { Text("部分内容同步失败，已成功的内容仍然保留"); TextButton(onClick = onOpenIssues) { Text("查看同步问题") } }
            SyncUiState.Failed -> { Text("同步失败，需要稍后重试"); TextButton(onClick = onOpenIssues) { Text("查看同步问题") } }
            is SyncUiState.Conflict -> { Text("有 ${state.count} 项修改需要处理"); TextButton(onClick = onOpenIssues) { Text("查看冲突") } }
            SyncUiState.ReauthenticationRequired -> Text("登录状态已失效，请重新登录")
        }
    }
}
