package com.example.account_book.di

import android.content.Context
import android.content.pm.ApplicationInfo
import com.example.account_book.auth.AndroidConnectivityObserver
import com.example.account_book.auth.AuthCoordinator
import com.example.account_book.auth.AuthState
import com.example.account_book.auth.BootstrapCoordinator
import com.example.account_book.auth.TokenCoordinator
import com.example.account_book.data.user.UserDatabaseManager
import com.example.account_book.network.client.ApiClientFactory
import com.example.account_book.network.client.ControlledApiClients
import com.example.account_book.network.client.SessionRefreshRecovery
import com.example.account_book.security.CredentialStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

internal class AppContainer(
    context: Context,
) : AutoCloseable {
    private val applicationContext = context.applicationContext
    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val refreshScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val started = AtomicBoolean(false)
    private val tokenCoordinator = TokenCoordinator()
    private val credentialStore = CredentialStore.create(applicationContext)
    private val databaseManager = UserDatabaseManager.create(applicationContext)
    private val isDebuggable = applicationContext.applicationInfo.flags and
        ApplicationInfo.FLAG_DEBUGGABLE != 0
    private val clientFactory = ApiClientFactory(
        isDebuggable = isDebuggable,
        releaseHttpsOrigins = emptySet(),
        tokenCoordinator = tokenCoordinator,
        credentialStore = credentialStore,
        refreshScope = refreshScope,
    )
    private var controlledClients: ControlledApiClients? = null
    private val authCoordinator = AuthCoordinator(tokenCoordinator, databaseManager)
    private val refreshRecovery = SessionRefreshRecovery { credential, preserve, publish ->
        clients().sessionRefreshRecovery.recover(credential, preserve, publish)
    }
    private val bootstrapCoordinator = BootstrapCoordinator(
        credentialStore = credentialStore,
        connectivityObserver = AndroidConnectivityObserver(applicationContext),
        refreshRecovery = refreshRecovery,
        authCoordinator = authCoordinator,
    )

    val authState: StateFlow<AuthState> = authCoordinator.state

    fun start() {
        if (started.compareAndSet(false, true)) {
            applicationScope.launch { bootstrapCoordinator.bootstrap() }
        }
    }

    override fun close() {
        applicationScope.cancel()
        refreshScope.cancel()
        synchronized(this) {
            controlledClients?.close()
            controlledClients = null
        }
    }

    @Synchronized
    private fun clients(): ControlledApiClients {
        controlledClients?.let { return it }
        val baseOrigin = if (isDebuggable) {
            DEBUG_EMULATOR_ORIGIN
        } else {
            throw IllegalStateException("APPROVED_HTTPS_ORIGIN_REQUIRED")
        }
        return clientFactory.create(baseOrigin).also { controlledClients = it }
    }

    override fun toString(): String = "AppContainer(redacted)"

    private companion object {
        const val DEBUG_EMULATOR_ORIGIN = "http://10.0.2.2:8080/"
    }
}
