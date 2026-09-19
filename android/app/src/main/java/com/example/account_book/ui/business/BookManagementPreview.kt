package com.example.account_book.ui.business

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FabPosition
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.example.account_book.AddTransactionScreen
import com.example.account_book.R
import com.example.account_book.data.user.CategoryType
import com.example.account_book.data.user.UserSyncState
import com.example.account_book.domain.category.Category
import com.example.account_book.domain.money.MoneyCents
import com.example.account_book.domain.transaction.NewTransaction
import com.example.account_book.domain.transaction.Transaction
import com.example.account_book.ui.theme.AccountBookTheme
import com.example.account_book.ui.theme.ProductIcon
import com.example.account_book.ui.theme.ProductIcons
import java.time.LocalDate
import java.util.UUID

private data class PreviewBook(
    val id: Int,
    val name: String,
    @DrawableRes val icon: Int,
    val shared: Boolean,
    val count: Int,
    val members: List<String>,
)

private val previewBookIcons = listOf(R.drawable.ic_home, R.drawable.ic_category, R.drawable.ic_account_balance_wallet)
private val previewCategories = listOf(
    Category("expense.food", "餐饮", CategoryType.EXPENSE, null, true),
    Category("income.salary", "工资", CategoryType.INCOME, null, true),
)

@Composable
internal fun BookManagementPreviewHost(
    initialFilter: BookFilter = BookFilter.ALL,
    initialBookId: Int? = null,
    initialBookDialog: Boolean = false,
    initialMemberDialog: Boolean = false,
) {
    val books = remember {
        mutableStateListOf(
            PreviewBook(1, "日常账本", R.drawable.ic_home, false, 12, emptyList()),
            PreviewBook(2, "家庭账本", R.drawable.ic_account_balance_wallet, true, 28, listOf("我", "家人")),
            PreviewBook(3, "情侣账本", R.drawable.ic_category, true, 16, listOf("我", "伴侣")),
        )
    }
    var filter by remember { mutableStateOf(initialFilter) }
    var selectedId by remember { mutableStateOf(initialBookId ?: if (initialMemberDialog) 2 else null) }
    var editingId by remember { mutableStateOf<Int?>(if (initialBookDialog) 1 else null) }
    var creatingShared by remember { mutableStateOf<Boolean?>(null) }
    var editingMembers by remember { mutableStateOf(initialMemberDialog) }
    var addingTransaction by remember { mutableStateOf(false) }
    var editingTransaction by remember { mutableStateOf<Transaction?>(null) }
    val transactionsByBook = remember {
        books.associate { book ->
            book.id to mutableStateListOf<Transaction>().apply {
                repeat(book.count) { index -> add(previewTransaction(book.id, index)) }
            }
        }.toMutableMap()
    }
    val selected = books.firstOrNull { it.id == selectedId }
    val selectedTransactions = selected?.let { transactionsByBook.getOrPut(it.id) { mutableStateListOf() } }

    BackHandler(selected != null || addingTransaction || editingTransaction != null) {
        when {
            editingTransaction != null -> editingTransaction = null
            addingTransaction -> addingTransaction = false
            else -> selectedId = null
        }
    }
    AccountBookTheme(darkTheme = false) {
        Scaffold(
            bottomBar = { ProductNavigationBar(ProductDestination.TRANSACTIONS) {} },
            floatingActionButton = {
                if (!addingTransaction && editingTransaction == null) HomeAddButton(true) {
                    if (selectedId == null) selectedId = books.firstOrNull { !it.shared }?.id ?: books.firstOrNull()?.id
                    addingTransaction = true
                }
            },
            floatingActionButtonPosition = FabPosition.End,
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding)) {
                if (selected == null) {
                    PreviewBookList(
                        books = books.map { book -> book.copy(count = transactionsByBook[book.id]?.size ?: 0) },
                        filter = filter,
                        onFilter = { filter = it },
                        onOpen = { selectedId = it.id },
                        onEdit = { editingId = it.id },
                        onCreate = { creatingShared = it },
                    )
                } else {
                    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { selectedId = null }) { ProductIcon(ProductIcons.Back, "返回账本") }
                            Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                                Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) { ProductIcon(selected.icon) }
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(selected.name, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                            IconButton(onClick = { editingId = selected.id }) { ProductIcon(R.drawable.ic_notes, "编辑账本") }
                        }
                        if (selected.shared) {
                            TextButton(onClick = { editingMembers = true }) { Text("编辑成员 · ${selected.members.size} 人") }
                        }
                        TransactionScreen(
                            state = BusinessUiState(categories = previewCategories, transactions = selectedTransactions.orEmpty()),
                            onAdd = { addingTransaction = true },
                            onEdit = { editingTransaction = it },
                            onDelete = { selectedTransactions?.remove(it) },
                            onRetryCategories = {},
                            title = "账本明细",
                        )
                    }
                }
                if ((addingTransaction || editingTransaction != null) && selected != null) {
                    AddTransactionScreen(
                        categories = previewCategories,
                        initial = editingTransaction,
                        onSave = { value ->
                            val existing = editingTransaction
                            if (existing == null) selectedTransactions?.add(value.toPreviewTransaction(selected.id))
                            else selectedTransactions?.let { list ->
                                val index = list.indexOf(existing)
                                if (index >= 0) list[index] = value.toPreviewTransaction(selected.id, existing)
                            }
                            addingTransaction = false
                            editingTransaction = null
                        },
                        onDismiss = { addingTransaction = false; editingTransaction = null },
                        bookLabel = "${selected.name} · ${if (selected.shared) "共享账本" else "私人账本"}",
                    )
                }
            }
        }
        creatingShared?.let { shared ->
            PreviewBookEditor(null, shared, onDismiss = { creatingShared = null }) { name, icon ->
                val id = (books.maxOfOrNull { it.id } ?: 0) + 1
                books.add(PreviewBook(id, name, icon, shared, 0, if (shared) listOf("我") else emptyList()))
                transactionsByBook[id] = mutableStateListOf()
                creatingShared = null
            }
        }
        editingId?.let { id ->
            books.firstOrNull { it.id == id }?.let { book ->
                PreviewBookEditor(book, book.shared, onDismiss = { editingId = null }) { name, icon ->
                    books[books.indexOfFirst { it.id == id }] = book.copy(name = name, icon = icon)
                    editingId = null
                }
            }
        }
        if (editingMembers && selected != null) {
            PreviewMemberEditor(selected, onDismiss = { editingMembers = false }) { members ->
                books[books.indexOfFirst { it.id == selected.id }] = selected.copy(members = members)
                editingMembers = false
            }
        }
    }
}

@Composable
private fun PreviewBookList(
    books: List<PreviewBook>,
    filter: BookFilter,
    onFilter: (BookFilter) -> Unit,
    onOpen: (PreviewBook) -> Unit,
    onEdit: (PreviewBook) -> Unit,
    onCreate: (Boolean) -> Unit,
) {
    val visible = books.filter { filter == BookFilter.ALL || it.shared == (filter == BookFilter.SHARED) }
    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        contentPadding = PaddingValues(bottom = 88.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Text("Preview 示例 · 非真实账户", style = MaterialTheme.typography.bodySmall) }
        item { Text("我的账本", style = MaterialTheme.typography.headlineSmall) }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BookFilter.entries.forEach { item ->
                    FilterChip(filter == item, { onFilter(item) }, { Text(item.label) }, Modifier.weight(1f))
                }
            }
        }
        listOf(false, true).filter { filter == BookFilter.ALL || it == (filter == BookFilter.SHARED) }.forEach { shared ->
            val section = visible.filter { it.shared == shared }
            item {
                Text(if (shared) "共享账本" else "私人账本", style = MaterialTheme.typography.titleMedium)
            }
            if (section.isNotEmpty()) {
                items(section, key = { it.id }) { book ->
                    Card(onClick = { onOpen(book) }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(8.dp)) {
                        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.primaryContainer) {
                                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { ProductIcon(book.icon) }
                            }
                            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                Text(book.name, style = MaterialTheme.typography.titleMedium)
                                Text(if (book.shared) "${book.count} 笔 · ${book.members.size} 位成员" else "${book.count} 笔", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            IconButton(onClick = { onEdit(book) }) { ProductIcon(R.drawable.ic_notes, "编辑${book.name}") }
                        }
                    }
                }
            }
            item {
                TextButton(onClick = { onCreate(shared) }, modifier = Modifier.fillMaxWidth()) { Text("新建账本") }
            }
        }
    }
}

@Composable
private fun PreviewBookEditor(
    initial: PreviewBook?,
    shared: Boolean,
    onDismiss: () -> Unit,
    onSave: (String, Int) -> Unit,
) {
    var name by remember(initial) { mutableStateOf(initial?.name.orEmpty()) }
    var icon by remember(initial) { mutableStateOf(initial?.icon ?: previewBookIcons.first()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "新建${if (shared) "共享" else "私人"}账本" else "编辑账本") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Preview 内存示例，不会保存到真实账户", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(name, { name = it }, label = { Text("账本名称") }, singleLine = true)
                Text("图标")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    previewBookIcons.forEach { resource ->
                        FilterChip(icon == resource, { icon = resource }, { ProductIcon(resource) })
                    }
                }
            }
        },
        confirmButton = { Button(onClick = { onSave(name.trim(), icon) }, enabled = name.isNotBlank()) { Text("保存") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun PreviewMemberEditor(book: PreviewBook, onDismiss: () -> Unit, onSave: (List<String>) -> Unit) {
    var text by remember(book) { mutableStateOf(book.members.joinToString("、")) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("编辑成员") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${book.name} · Preview 内存示例", style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(text, { text = it }, label = { Text("成员，用顿号分隔") })
            }
        },
        confirmButton = {
            Button(onClick = { onSave(text.split('、').map(String::trim).filter(String::isNotBlank)) }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Preview(name = "账本管理 · 可交互示例", widthDp = 390, heightDp = 844)
@Composable
private fun BookManagementInteractivePreview() = BookManagementPreviewHost()

@Preview(name = "账本管理 · 编辑弹窗", widthDp = 390, heightDp = 844)
@Composable
private fun BookEditorOpenPreview() = BookManagementPreviewHost(initialBookDialog = true)

@Preview(name = "账本管理 · 成员弹窗", widthDp = 390, heightDp = 844)
@Composable
private fun MemberEditorOpenPreview() = BookManagementPreviewHost(initialMemberDialog = true)

private fun previewTransaction(bookId: Int, index: Int) = Transaction(
    UUID(bookId.toLong(), index.toLong()), null, "preview-$bookId", UUID(bookId.toLong(), index.toLong()),
    MoneyCents.parse("36.00"), "expense.food", CategoryType.EXPENSE,
    "Preview 示例餐费", null, LocalDate.of(2026, 9, 17).minusDays(index.toLong()), 0, UserSyncState.SYNCED,
)

private fun NewTransaction.toPreviewTransaction(bookId: Int, original: Transaction? = null) = Transaction(
    original?.localId ?: UUID.randomUUID(), original?.remoteId, "preview-$bookId",
    original?.clientTransactionId ?: UUID.randomUUID(), amount, categoryCode, type, remark,
    merchant, occurredOn, original?.serverVersion ?: 0, UserSyncState.SYNCED,
)
