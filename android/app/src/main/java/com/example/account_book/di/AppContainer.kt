package com.example.account_book.di

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build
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
import com.example.account_book.security.DeviceIdentityStore
import com.example.account_book.ui.auth.AuthUiCredentialStore
import com.example.account_book.ui.auth.AuthUiDependencies
import com.example.account_book.ui.auth.AuthUiStateMachine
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

    suspend fun personalBookRuntime(): PersonalBookRuntime = authCoordinator.withAuthenticatedComponent { component ->
        val expected = tokenCoordinator.authorizationSnapshot()?.canonicalUserId
            ?: throw IllegalStateException("AUTHENTICATED_IDENTITY_UNAVAILABLE")
        check(component.ownerMatches(expected) && component.databaseHandle().userId == expected) {
            "AUTHENTICATED_IDENTITY_MISMATCH"
        }
        component.personalBookRuntime(clients().businessApi) {
            tokenCoordinator.authorizationSnapshot()?.canonicalUserId
        }
    }

    fun authUiDependencies(): AuthUiDependencies {
        val apiClients = clients()
        return AuthUiDependencies(
            publicAuthApi = apiClients.publicAuthApi,
            protectedAuthApi = apiClients.protectedAuthApi,
            credentialStore = object : AuthUiCredentialStore {
                override fun save(userId: String, refreshToken: ByteArray) =
                    credentialStore.save(userId, refreshToken)

                override fun invalidateIfMatches(userId: String, refreshToken: ByteArray): Boolean =
                    credentialStore.invalidateIfMatches(userId, refreshToken)

                override fun clear() = credentialStore.clear()

                override fun toString(): String = "AuthUiCredentialStore(redacted)"
            },
            stateMachine = object : AuthUiStateMachine {
                override val state: StateFlow<AuthState> = authCoordinator.state

                override suspend fun beginRegistration() = authCoordinator.beginRegistration()
                override suspend fun cancelRegistration() = authCoordinator.cancelRegistration()
                override suspend fun awaitEmailVerification() = authCoordinator.awaitEmailVerification()
                override suspend fun beginAuthentication(userId: String) =
                    authCoordinator.beginRestoringSession(userId)

                override suspend fun completeAuthentication(
                    attempt: com.example.account_book.auth.RecoveryAttempt,
                    session: com.example.account_book.auth.AccessSession,
                ): Boolean = authCoordinator.completeRecovery(attempt, session) != null

                override suspend fun signOut() = authCoordinator.signOut()
                override suspend fun lockCurrentSession() = authCoordinator.lockCurrentSession()
                override suspend fun retryBootstrap() = bootstrapCoordinator.bootstrap()
                override suspend fun fatalLocalDataError() = authCoordinator.fatalLocalDataError()

                override fun toString(): String = "AuthUiStateMachine(redacted)"
            },
            deviceId = DeviceIdentityStore.create(applicationContext).getOrCreate(),
            deviceName = Build.MODEL.take(MAX_DEVICE_NAME_LENGTH),
        )
    }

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
        const val MAX_DEVICE_NAME_LENGTH = 64
    }
}
