package com.example.account_book
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
@Composable internal fun ProfileScreen(onLogout:()->Unit,onSyncIssues:()->Unit={}){TextButton(onClick=onSyncIssues){Text("同步问题")};TextButton(onClick=onLogout){Text("退出账号")}}
