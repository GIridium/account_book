package com.example.account_book.ui.business

import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Text
import com.example.account_book.R
import com.example.account_book.ui.theme.ProductIcon
import androidx.compose.runtime.Composable

internal enum class ProductDestination(val label: String, val icon: Int) {
    HOME("首页", R.drawable.ic_home),
    TRANSACTIONS("账本", R.drawable.ic_receipt_long),
    AI("AI", R.drawable.ic_category),
    BUDGETS("统计", R.drawable.ic_trending_up),
    PROFILE("我的", R.drawable.ic_person),
}

@Composable
internal fun ProductNavigationBar(
    selected: ProductDestination,
    onSelected: (ProductDestination) -> Unit,
) {
    NavigationBar {
        ProductDestination.entries.forEach { destination ->
            NavigationBarItem(
                selected = selected == destination,
                onClick = { onSelected(destination) },
                icon = { ProductIcon(destination.icon) },
                label = { Text(destination.label) },
            )
        }
    }
}
