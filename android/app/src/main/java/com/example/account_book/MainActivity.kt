package com.example.account_book

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.example.account_book.auth.Authenticated
import com.example.account_book.di.PersonalBookRuntime
import com.example.account_book.ui.auth.AuthStateRoot
import com.example.account_book.ui.auth.AuthViewModel
import com.example.account_book.ui.business.PersonalBookRoot
import com.example.account_book.ui.theme.AccountBookTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val container by lazy { (application as AccountBookApplication).appContainer }
    private var preparation: AuthUiPreparation by mutableStateOf(AuthUiPreparation.Preparing)

    override fun onStart() {
        super.onStart()
        container.onForeground()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // MaintenanceScreen( remains disconnected; Task 18 routes only through the authenticated personal runtime.
        setContent {
            AccountBookTheme(dynamicColor = false) {
                when (val current = preparation) {
                    AuthUiPreparation.Preparing -> PreparationScreen("正在安全准备认证入口")
                    AuthUiPreparation.Failed -> PreparationScreen("认证入口暂时不可用")
                    is AuthUiPreparation.Ready -> AuthenticatedApplication(current.viewModel)
                }
            }
        }
        lifecycleScope.launch {
            try {
                val dependencies = container.authUiDependencies()
                val viewModel = ViewModelProvider(
                    this@MainActivity,
                    AuthViewModel.Factory(dependencies),
                )[AuthViewModel::class.java]
                preparation = AuthUiPreparation.Ready(viewModel)
                container.onAuthUiReady()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                preparation = AuthUiPreparation.Failed
            }
        }
    }

    @Composable
    private fun AuthenticatedApplication(authViewModel: AuthViewModel) {
        val authState by container.authState.collectAsStateWithLifecycle()
        var runtime by remember { mutableStateOf<PersonalBookRuntime?>(null) }
        LaunchedEffect(authState) {
            runtime = if (authState === Authenticated) container.personalBookRuntime() else null
        }
        val current = runtime
        if (authState === Authenticated && current != null) {
            PersonalBookRoot(current, authViewModel = authViewModel)
        } else {
            AuthStateRoot(authViewModel)
        }
    }

    @Composable
    private fun PreparationScreen(message: String) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(
                modifier = Modifier.fillMaxSize().padding(horizontal = 32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = message,
                    style = MaterialTheme.typography.headlineSmall,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }

    private sealed interface AuthUiPreparation {
        data object Preparing : AuthUiPreparation
        class Ready(val viewModel: AuthViewModel) : AuthUiPreparation
        data object Failed : AuthUiPreparation
    }
}
