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
    if (state === SyncUiState.Idle || state === SyncUiState.Success) return
    Column(
        Modifier.fillMaxWidth().padding(vertical = 8.dp).semantics {
            contentDescription = "数据更新状态"
        },
    ) {
        when (state) {
            SyncUiState.Idle, SyncUiState.Success -> Unit
            SyncUiState.Offline -> Text("当前离线，数据已保存在本机，联网后将自动更新。")
            SyncUiState.Syncing -> {
                Text("正在更新数据")
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            is SyncUiState.PartialFailure -> {
                Text(if (state.hasPersistentIssue) "部分数据暂时无法更新" else "部分数据暂时无法更新，请稍后重试")
                if (state.hasPersistentIssue) TextButton(onClick = onOpenIssues) { Text("查看数据更新问题") }
            }
            is SyncUiState.Failed -> {
                Text(if (state.hasPersistentIssue) "数据更新失败，请重试" else "数据暂时无法更新，请稍后重试")
                if (state.hasPersistentIssue) TextButton(onClick = onOpenIssues) { Text("查看数据更新问题") }
            }
            is SyncUiState.Conflict -> {
                Text("有 ${state.count} 项需要处理")
                TextButton(onClick = onOpenIssues) { Text("查看详情") }
            }
            SyncUiState.ReauthenticationRequired -> Text("登录状态已失效，请重新登录")
        }
    }
}
