package com.example.account_book.ui.sync

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.account_book.sync.ConflictListItem
import com.example.account_book.sync.PersistentFailureListItem
import java.time.Instant
import java.time.ZoneId

@Composable
internal fun ConflictListScreen(
    items: List<ConflictListItem>,
    failures: List<PersistentFailureListItem>,
    notice: String?,
    onSelect: (ConflictListItem) -> Unit,
    onBack: () -> Unit,
) {
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text("同步冲突")
        notice?.let { Text(it) }
        if (items.isEmpty() && failures.isEmpty()) Text("当前没有需要处理的同步问题")
        failures.forEach { failure ->
            val entity = if (failure.entityType.name == "TRANSACTION") "账目" else "预算"
            Text(if (failure.retryable) "$entity 同步失败，将稍后重试" else "$entity 同步失败，需要处理")
        }
        LazyColumn(Modifier.fillMaxWidth()) {
            items(items, key = { it.conflictId }) { item ->
                Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Column(Modifier.padding(12.dp)) {
                        Text(item.localSummary)
                        Text(Instant.ofEpochMilli(item.createdAt).atZone(ZoneId.systemDefault()).toLocalDate().toString())
                        Button(onClick = { onSelect(item) }) { Text("查看详情") }
                    }
                }
            }
        }
        TextButton(onClick = onBack) { Text("返回个人账本") }
    }
}
