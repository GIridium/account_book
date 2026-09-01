package com.example.account_book.ui.business

import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable

internal enum class ProductDestination(val label: String, val symbol: String) {
    HOME("首页", "首"),
    TRANSACTIONS("账目", "账"),
    BUDGETS("预算", "预"),
    PROFILE("我的", "我"),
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
                icon = { Text(destination.symbol) },
                label = { Text(destination.label) },
            )
        }
    }
}
