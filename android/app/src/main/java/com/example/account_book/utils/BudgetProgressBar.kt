package com.example.account_book.utils
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.example.account_book.domain.budget.BudgetCents
@Composable internal fun BudgetProgressBar(category:String,limitCents:Long,spentCents:Long){Text(category+"  已用 ¥"+BudgetCents.format(spentCents)+" / ¥"+BudgetCents.format(limitCents))}
