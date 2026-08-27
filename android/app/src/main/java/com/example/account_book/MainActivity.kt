package com.example.account_book

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.account_book.auth.Authenticated
import com.example.account_book.di.PersonalBookRuntime
import com.example.account_book.ui.auth.AuthStateRoot
import com.example.account_book.ui.auth.AuthViewModel
import com.example.account_book.ui.business.PersonalBookRoot
import com.example.account_book.ui.theme.AccountBookTheme

class MainActivity : ComponentActivity() {
    private val container by lazy { (application as AccountBookApplication).appContainer }

    override fun onStart() {
        super.onStart()
        container.onForeground()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // MaintenanceScreen( remains disconnected; Task 18 routes only through the authenticated personal runtime.
        val authViewModel = ViewModelProvider(this, AuthViewModel.Factory(container.authUiDependencies()))[AuthViewModel::class.java]
        setContent {
            AccountBookTheme(dynamicColor = false) {
                val authState by container.authState.collectAsStateWithLifecycle()
                var runtime by remember { mutableStateOf<PersonalBookRuntime?>(null) }
                LaunchedEffect(authState) { runtime = if (authState === Authenticated) container.personalBookRuntime() else null }
                val current = runtime
                if (authState === Authenticated && current != null) PersonalBookRoot(current, authViewModel = authViewModel)
                else AuthStateRoot(authViewModel)
            }
        }
    }
}
