package com.example.account_book.ui.business

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.example.account_book.domain.transaction.Transaction
import com.example.account_book.ui.theme.AccountBookTheme

internal enum class BookFilter(val label: String) { ALL("全部"), PERSONAL("私人"), SHARED("共享") }
private data class BookCardModel(val name: String, val shared: Boolean, val count: Int)

@Composable
internal fun BookScreen(
    transactions: List<Transaction>,
    filter: BookFilter,
    onFilterChange: (BookFilter) -> Unit,
    onOpenPersonal: () -> Unit,
) {
    BookList(
        listOf(BookCardModel("日常账本", false, ProductBookPresentation.filterTransactions(transactions, TransactionFilter()).size)),
        filter, onFilterChange, { onOpenPersonal() },
    )
}

@Composable
private fun BookList(books: List<BookCardModel>, filter: BookFilter, onFilter: (BookFilter) -> Unit, onOpen: (BookCardModel) -> Unit) {
    LazyColumn(contentPadding = PaddingValues(bottom = 88.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item { Text("我的账本", style = MaterialTheme.typography.headlineSmall) }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BookFilter.entries.forEach { item -> FilterChip(filter == item, { onFilter(item) }, { Text(item.label) }, modifier = Modifier.weight(1f)) }
            }
        }
        val visible = books.filter { filter == BookFilter.ALL || it.shared == (filter == BookFilter.SHARED) }
        if (visible.isEmpty()) item {
            Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceVariant) {
                Column(Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("共享账本暂未开放", style = MaterialTheme.typography.titleMedium)
                    Text("目前可以在日常账本记录个人收支。", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        listOf(false, true).forEach { shared ->
            val section = visible.filter { it.shared == shared }
            if (section.isNotEmpty()) item { Text(if (shared) "共享账本" else "私人账本", style = MaterialTheme.typography.titleMedium) }
            items(section) { book ->
                Card(onClick = { onOpen(book) }, modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth().padding(20.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.primaryContainer) {
                            Box(Modifier.size(48.dp), contentAlignment = androidx.compose.ui.Alignment.Center) {
                                com.example.account_book.ui.theme.ProductIcon(if (book.shared) com.example.account_book.R.drawable.ic_person else com.example.account_book.R.drawable.ic_home)
                            }
                        }
                        Text(book.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        Text("${book.count} 笔", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("›", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Preview(name = "账本 · 示例非真实账户", widthDp = 390, heightDp = 844)
@Composable
private fun BooksSamplePreview() = BookManagementPreviewHost(initialFilter = BookFilter.ALL)

@Preview(name = "共享示例 · 非真实账户", widthDp = 390, heightDp = 844)
@Composable
private fun SharedSamplePreview() = BookManagementPreviewHost(initialFilter = BookFilter.SHARED)

@Preview(name = "共享空态 · 小屏", widthDp = 320, heightDp = 700)
@Composable
private fun BooksEmptyPreview() = BooksPreview(BookFilter.SHARED, false)

@Composable
private fun BooksPreview(initial: BookFilter, samples: Boolean) {
    AccountBookTheme(darkTheme = false) {
        var filter by remember { mutableStateOf(initial) }
        Scaffold(bottomBar = { ProductNavigationBar(ProductDestination.TRANSACTIONS) {} }, floatingActionButton = { HomeAddButton(true) {} }, floatingActionButtonPosition = FabPosition.End) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).padding(16.dp)) {
                Text("Preview 示例 · 非真实账户")
                BookList(if (samples) listOf(BookCardModel("日常账本", false, 12), BookCardModel("家庭账本", true, 28), BookCardModel("情侣账本", true, 16)) else listOf(BookCardModel("日常账本", false, 0)), filter, { filter = it }, {})
            }
        }
    }
}

@Preview(name = "日常明细 · 示例", widthDp = 390, heightDp = 844)
@Composable
private fun PersonalDetailPreview() = BookManagementPreviewHost(initialBookId = 1)

@Preview(name = "家庭明细 · 示例", widthDp = 390, heightDp = 844)
@Composable
private fun FamilyDetailPreview() = BookManagementPreviewHost(initialBookId = 2)

@Preview(name = "情侣明细 · 示例", widthDp = 390, heightDp = 844)
@Composable
private fun CoupleDetailPreview() = BookManagementPreviewHost(initialBookId = 3)

@Composable
private fun BookDetailPreview(name: String) {
    val food = com.example.account_book.domain.category.Category("expense.food", "餐饮", com.example.account_book.data.user.CategoryType.EXPENSE, null, true)
    val state = BusinessUiState(categories = listOf(food), transactions = listOf(Transaction(java.util.UUID(0, 1), null, "personal", java.util.UUID(0, 1), com.example.account_book.domain.money.MoneyCents.parse("36.00"), food.code, food.type, "示例餐费", null, java.time.LocalDate.of(2026, 9, 17), 0, com.example.account_book.data.user.UserSyncState.SYNCED)))
    AccountBookTheme(darkTheme = false) {
        Scaffold(bottomBar = { ProductNavigationBar(ProductDestination.TRANSACTIONS) {} }, floatingActionButton = { HomeAddButton(true) {} }, floatingActionButtonPosition = FabPosition.End) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp)) {
                Text("$name · Preview 示例 · 非真实账户")
                TransactionScreen(state, {}, {}, {}, {}, title = "${name}账本")
            }
        }
    }
}
