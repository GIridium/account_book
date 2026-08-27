package com.example.account_book.ui.sync

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.account_book.sync.ConflictListItem
import com.example.account_book.sync.ConflictResolutionAction

@Composable
internal fun ConflictDetailScreen(
    item: ConflictListItem,
    online: Boolean,
    submitting: Boolean,
    notice: String?,
    onResolve: (ConflictResolutionAction) -> Unit,
    onBack: () -> Unit,
) {
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text("冲突详情")
        Text(item.localSummary)
        Text("不会显示服务器原始响应或敏感内容")
        if (!online) Text("需要联网后才能选择服务器状态")
        notice?.let { Text(it) }
        Button(onClick = { onResolve(ConflictResolutionAction.KEEP_LOCAL_AND_RETRY) }, enabled = online && !submitting) {
            Text("保留本地修改并重试")
        }
        Button(onClick = { onResolve(ConflictResolutionAction.ACCEPT_SERVER) }, enabled = online && !submitting) {
            Text("采用服务器版本")
        }
        OutlinedButton(onClick = { onResolve(ConflictResolutionAction.DEFER) }, enabled = !submitting) { Text("暂不处理") }
        OutlinedButton(onClick = onBack, enabled = !submitting) { Text("返回冲突列表") }
    }
}
