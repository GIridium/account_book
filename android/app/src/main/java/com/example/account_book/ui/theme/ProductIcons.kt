package com.example.account_book.ui.theme

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.example.account_book.R

/** Final visual vocabulary; status icons never create or alter status behavior. */
internal object ProductIcons {
    val Account = R.drawable.ic_person
    val Email = R.drawable.ic_mail_outline
    val Password = R.drawable.ic_lock
    val Verification = R.drawable.ic_verified_user
    val Date = R.drawable.ic_event
    val Note = R.drawable.ic_notes
    val Refresh = R.drawable.ic_refresh
    val Offline = R.drawable.ic_cloud_off
    val Conflict = R.drawable.ic_sync_problem
    val Error = R.drawable.ic_error_outline
    val Success = R.drawable.ic_check_circle_outline
    val Back = R.drawable.ic_arrow_back
    val Add = R.drawable.ic_add
    // Currency is the literal ¥ alongside formatted cents, never a dollar icon.
}

/** Stable API category codes; unknown and historical codes keep a neutral icon. */
@DrawableRes
internal fun categoryIcon(code: String): Int = when (code) {
    "expense.food" -> R.drawable.ic_restaurant
    "expense.transport" -> R.drawable.ic_directions_bus
    "expense.shopping" -> R.drawable.ic_shopping_bag
    "expense.entertainment" -> R.drawable.ic_sports_esports
    "expense.study" -> R.drawable.ic_school
    "expense.housing" -> R.drawable.ic_home
    "expense.medical" -> R.drawable.ic_local_hospital
    "income.salary", "income.part_time" -> R.drawable.ic_work_outline
    "income.overtime" -> R.drawable.ic_schedule
    "income.bonus" -> R.drawable.ic_emoji_events
    "income.business" -> R.drawable.ic_storefront
    "income.investment" -> R.drawable.ic_trending_up
    "income.gift" -> R.drawable.ic_redeem
    "expense.other", "income.other" -> R.drawable.ic_category
    else -> R.drawable.ic_category
}

@Composable
internal fun ProductIcon(@DrawableRes resource: Int, description: String? = null) {
    Icon(painterResource(resource), contentDescription = description, modifier = Modifier.size(24.dp))
}

@Composable
internal fun CategoryLabel(code: String, label: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        ProductIcon(categoryIcon(code))
        Text(label)
    }
}
