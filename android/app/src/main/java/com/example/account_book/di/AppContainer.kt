package com.example.account_book.di

import android.content.Context
import android.content.pm.ApplicationInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import com.example.account_book.auth.AndroidConnectivityObserver
import com.example.account_book.auth.AuthCoordinator
import com.example.account_book.auth.AuthState
import com.example.account_book.auth.BootstrapCoordinator
import com.example.account_book.auth.LogoutCoordinator
import com.example.account_book.auth.TokenCoordinator
import com.example.account_book.auth.hasValidatedInternet
import com.example.account_book.auth.networkStatePermissionConfigurationError
import com.example.account_book.data.user.UserDatabaseManager
import com.example.account_book.network.client.ApiClientFactory
import com.example.account_book.network.client.ControlledApiClients
import com.example.account_book.network.client.SessionRefreshRecovery
import com.example.account_book.security.CredentialStore
import com.example.account_book.security.DeviceIdentityStore
import com.example.account_book.sync.PullAuthenticationState
import com.example.account_book.sync.SyncTrigger
import com.example.account_book.ui.auth.AuthUiCredentialStore
import com.example.account_book.ui.auth.AuthUiDependencies
import com.example.account_book.ui.auth.AuthUiStateMachine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

internal class AndroidBuildEnvironment(
    val fingerprint: String,
    val model: String,
    val manufacturer: String,
    val brand: String,
    val device: String,
    val product: String,
    val hardware: String,
) {
    override fun toString(): String = "AndroidBuildEnvironment(redacted)"

    companion object {
        fun current(): AndroidBuildEnvironment = AndroidBuildEnvironment(
            fingerprint = Build.FINGERPRINT,
            model = Build.MODEL,
            manufacturer = Build.MANUFACTURER,
            brand = Build.BRAND,
            device = Build.DEVICE,
            product = Build.PRODUCT,
            hardware = Build.HARDWARE,
        )
    }
}

internal object DebugBackendOriginSelector {
    fun select(
        isDebuggable: Boolean,
        environment: AndroidBuildEnvironment = AndroidBuildEnvironment.current(),
    ): String {
        check(isDebuggable) { "APPROVED_HTTPS_ORIGIN_REQUIRED" }
        return if (isStandardEmulator(environment)) EMULATOR_ORIGIN else PHYSICAL_LOOPBACK_ORIGIN
    }

    private fun isStandardEmulator(environment: AndroidBuildEnvironment): Boolean {
        val fingerprint = environment.fingerprint.lowercase()
        val model = environment.model.lowercase()
        val manufacturer = environment.manufacturer.lowercase()
        val brand = environment.brand.lowercase()
        val device = environment.device.lowercase()
        val product = environment.product.lowercase()
        val hardware = environment.hardware.lowercase()
        return fingerprint.startsWith("generic") ||
            fingerprint.startsWith("unknown") ||
            model.contains("google_sdk") ||
            model.contains("emulator") ||
            model.contains("android sdk built for") ||
            manufacturer.contains("genymotion") ||
            hardware == "goldfish" ||
            hardware == "ranchu" ||
            product.contains("sdk_gphone") ||
            product.contains("emulator") ||
            product.contains("simulator") ||
            (brand.startsWith("generic") && device.startsWith("generic"))
    }

    private const val EMULATOR_ORIGIN = "http://10.0.2.2:8080/"
    private const val PHYSICAL_LOOPBACK_ORIGIN = "http://127.0.0.1:8080/"
}

internal class AppContainer(
    context: Context,
) : AutoCloseable {
    private val applicationContext = context.applicationContext
    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val refreshScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val started = AtomicBoolean(false)
    private val authenticationRuntimeStarted = AtomicBoolean(false)
    private val connectivityObserver = AndroidConnectivityObserver(applicationContext)
    private val connectivityManager = applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private var networkCallbackRegistered = false
    private var observedDefaultNetwork: Network? = null
    @Volatile private var activeRuntime: PersonalBookRuntime? = null
    private val tokenCoordinator = TokenCoordinator()
    private val credentialStore by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        CredentialStore.create(applicationContext)
    }
    private val databaseManager by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        UserDatabaseManager.create(applicationContext)
    }
    private val isDebuggable = applicationContext.applicationInfo.flags and
        ApplicationInfo.FLAG_DEBUGGABLE != 0
    private val clientFactory by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        ApiClientFactory(
            isDebuggable = isDebuggable,
            releaseHttpsOrigins = emptySet(),
            tokenCoordinator = tokenCoordinator,
            credentialStore = credentialStore,
            refreshScope = refreshScope,
        )
    }
    private var controlledClients: ControlledApiClients? = null
    private val authCoordinator by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        AuthCoordinator(tokenCoordinator, databaseManager)
    }
    private val refreshRecovery by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        SessionRefreshRecovery { credential, preserve, publish ->
            clients().sessionRefreshRecovery.recover(credential, preserve, publish)
        }
    }
    private val bootstrapCoordinator by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        BootstrapCoordinator(
            credentialStore = credentialStore,
            connectivityObserver = connectivityObserver,
            refreshRecovery = refreshRecovery,
            authCoordinator = authCoordinator,
        )
    }
    private val logoutCoordinator by lazy {
        LogoutCoordinator(
            protectedAuthApi = clients().protectedAuthApi,
            credentialStore = credentialStore,
            authCoordinator = authCoordinator,
            connectivity = connectivityObserver,
            rebootstrap = bootstrapCoordinator::bootstrap,
            onLocalSessionClosed = {
                activeRuntime?.sync?.revoke()
                activeRuntime = null
            },
        )
    }
    private val authUiDependenciesPreparation by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        applicationScope.async(Dispatchers.IO) { createAuthUiDependencies() }
    }

    val authState: StateFlow<AuthState>
        get() = authCoordinator.state

    suspend fun personalBookRuntime(): PersonalBookRuntime = authCoordinator.withAuthenticatedComponent { component ->
        val expected = tokenCoordinator.authorizationSnapshot()?.canonicalUserId
            ?: throw IllegalStateException("AUTHENTICATED_IDENTITY_UNAVAILABLE")
        check(component.ownerMatches(expected) && component.databaseHandle().userId == expected) {
            "AUTHENTICATED_IDENTITY_MISMATCH"
        }
        component.personalBookRuntime(
            businessApi = clients().businessApi,
            currentAuthentication = {
                tokenCoordinator.authorizationSnapshot()?.let {
                    PullAuthenticationState(it.canonicalUserId, it.generation)
                }
            },
            isOnline = connectivityObserver::isOnline,
            onReauthenticationRequired = {
                runCatching { authCoordinator.lockCurrentSession() }
            },
        ).also { runtime ->
            activeRuntime = runtime
            runtime.sync.networkChanged(connectivityObserver.isOnline())
            runtime.sync.request(SyncTrigger.AUTHENTICATED)
        }
    }

    suspend fun authUiDependencies(): AuthUiDependencies = authUiDependenciesPreparation.await()

    private fun createAuthUiDependencies(): AuthUiDependencies {
        val deviceId = DeviceIdentityStore.create(applicationContext).getOrCreate()
        val apiClients = clients()
        return AuthUiDependencies(
            publicAuthApi = apiClients.publicAuthApi,
            protectedAuthApi = apiClients.protectedAuthApi,
            credentialStore = object : AuthUiCredentialStore {
                override fun save(userId: String, refreshToken: ByteArray) =
                    credentialStore.save(userId, refreshToken)

                override fun invalidateIfMatches(userId: String, refreshToken: ByteArray): Boolean =
                    credentialStore.invalidateIfMatches(userId, refreshToken)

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
            logoutCoordinator = logoutCoordinator,
            deviceId = deviceId,
            deviceName = Build.MODEL.take(MAX_DEVICE_NAME_LENGTH),
        )
    }

    fun start() {
        if (started.compareAndSet(false, true)) {
            registerNetworkCallback()
            applicationScope.launch { runCatching { authUiDependenciesPreparation.await() } }
        }
    }

    fun onAuthUiReady() {
        check(started.get()) { "APP_CONTAINER_NOT_STARTED" }
        if (authenticationRuntimeStarted.compareAndSet(false, true)) {
            applicationScope.launch { bootstrapCoordinator.bootstrap() }
        }
    }

    fun onForeground() {
        activeRuntime?.sync?.request(SyncTrigger.FOREGROUND)
    }

    override fun close() {
        activeRuntime?.sync?.revoke()
        activeRuntime = null
        if (networkCallbackRegistered) {
            runCatching { connectivityManager.unregisterNetworkCallback(networkCallback) }
            networkCallbackRegistered = false
        }
        observedDefaultNetwork = null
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
        val baseOrigin = DebugBackendOriginSelector.select(isDebuggable)
        return clientFactory.create(baseOrigin).also { controlledClients = it }
    }

    override fun toString(): String = "AppContainer(redacted)"

    private fun registerNetworkCallback() {
        if (networkCallbackRegistered) return
        try {
            connectivityManager.registerDefaultNetworkCallback(networkCallback)
            networkCallbackRegistered = true
        } catch (_: SecurityException) {
            networkStatePermissionConfigurationError()
        }
    }

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
            observedDefaultNetwork = network
            activeRuntime?.sync?.networkChanged(capabilities.hasValidatedInternet())
        }

        override fun onLost(network: Network) {
            if (observedDefaultNetwork != null && observedDefaultNetwork != network) return
            observedDefaultNetwork = null
            activeRuntime?.sync?.networkChanged(false)
        }
    }

    private companion object {
        const val MAX_DEVICE_NAME_LENGTH = 64
    }
}
