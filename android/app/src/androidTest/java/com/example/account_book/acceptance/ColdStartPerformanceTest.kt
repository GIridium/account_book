package com.example.account_book.acceptance

import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.os.Process
import android.os.StrictMode
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.account_book.AccountBookApplication
import com.example.account_book.MainActivity
import com.example.account_book.auth.AccessSession
import com.example.account_book.auth.AuthCoordinator
import com.example.account_book.auth.Authenticated
import com.example.account_book.auth.AuthorizationSnapshot
import com.example.account_book.auth.BootstrapCoordinator
import com.example.account_book.auth.ConnectivityObserver
import com.example.account_book.auth.RefreshRecovered
import com.example.account_book.auth.RefreshRecoveryResult
import com.example.account_book.auth.TokenCoordinator
import com.example.account_book.data.user.DatabaseLifecycleEvent
import com.example.account_book.data.user.UserDatabaseFiles
import com.example.account_book.data.user.UserDatabaseInstrumentationRuntime
import com.example.account_book.data.user.UserDatabaseLifecycleObserver
import com.example.account_book.data.user.UserDatabaseManager
import com.example.account_book.network.client.ApiClientFactory
import com.example.account_book.network.client.SessionRefreshRecovery
import com.example.account_book.network.model.v5.RegisterRequestDto
import com.example.account_book.network.model.v5.VerifyEmailRequestDto
import com.example.account_book.security.CredentialStore
import com.example.account_book.security.DeviceIdentityStore
import com.example.account_book.security.RefreshCredential
import com.example.account_book.security.RefreshCredentialStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executor

@RunWith(AndroidJUnit4::class)
class ColdStartPerformanceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private var runtime: UserDatabaseInstrumentationRuntime? = null
    private var auth: AuthCoordinator? = null

    @After
    fun cleanupControlledResources() = runBlocking {
        auth?.signOut()
        runtime?.clearInstrumentationResources(setOf(CONTROLLED_USER))
        auth = null
        runtime = null
    }

    @Test
    fun controlledBootstrapRecordsEveryApprovedSegmentWithoutMainThreadIo() = runBlocking {
        assertFalse(Thread.currentThread() === Looper.getMainLooper().thread)
        val marks = PerformanceMarks()
        val databaseRuntime = UserDatabaseManager.createForInstrumentation(
            context = context,
            installationIdentity = CONTROLLED_INSTALLATION,
            lifecycleObserver = UserDatabaseLifecycleObserver { event ->
                when (event) {
                    DatabaseLifecycleEvent.DATABASE_OPENING -> marks.databaseOpening = SystemClock.elapsedRealtimeNanos()
                    DatabaseLifecycleEvent.HANDLE_PUBLISHED -> marks.databasePublished = SystemClock.elapsedRealtimeNanos()
                    else -> Unit
                }
            },
        ).also { runtime = it }
        val tokenCoordinator = TokenCoordinator()
        val coordinator = AuthCoordinator(tokenCoordinator, databaseRuntime.manager).also { auth = it }
        val recovery = TimedControlledRecovery(marks)
        val bootstrap = BootstrapCoordinator(
            credentialStore = SingleCredentialStore(),
            connectivityObserver = ConnectivityObserver { true },
            refreshRecovery = recovery,
            authCoordinator = coordinator,
        )

        marks.bootstrapStarted = SystemClock.elapsedRealtimeNanos()
        withTimeout(30_000) { bootstrap.bootstrap() }
        marks.bootstrapCompleted = SystemClock.elapsedRealtimeNanos()

        assertSame(Authenticated, coordinator.state.value)
        assertEquals(1, recovery.calls)
        assertEquals(1, coordinator.activeHandleCountForTest())
        requireNotNull(coordinator.currentComponentForTest())
        marks.componentVerified = SystemClock.elapsedRealtimeNanos()

        val applicationViolations = CopyOnWriteArrayList<String>()
        val platformObservations = CopyOnWriteArrayList<String>()
        val previousPolicy = installStrictMainThreadPolicy(applicationViolations, platformObservations)
        try {
            marks.activityStarted = SystemClock.elapsedRealtimeNanos()
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { activity -> assertTrue(activity.window.decorView.isShown) }
                instrumentation.waitForIdleSync()
            }
            marks.activityFirstFrame = SystemClock.elapsedRealtimeNanos()
        } finally {
            instrumentation.runOnMainSync { StrictMode.setThreadPolicy(previousPolicy) }
        }

        assertTrue(
            "Application main-thread disk/network I/O detected: ${applicationViolations.map(::redactViolation)}",
            applicationViolations.isEmpty(),
        )
        marks.requireOrderedAndFinite()
        val summary = marks.safeSummary(
            processAgeMillis = processAgeMillis(),
            platformIoObservations = platformObservations.size,
        )
        instrumentation.sendStatus(
            PERFORMANCE_STATUS_CODE,
            Bundle().apply { putString("stream", "$summary\n") },
        )
    }

    @Test
    fun prepareRealBackendCredentialForPhysicalColdStart() = runBlocking {
        val arguments = InstrumentationRegistry.getArguments()
        val runId = arguments.getString("task25RunId")
        val backendOrigin = arguments.getString("task25BackendOrigin")
        val fixtureOrigin = arguments.getString("task25FixtureOrigin")
        assumeTrue(
            "Real cold-start preparation requires the explicit Task 25 harness",
            !runId.isNullOrBlank() && !backendOrigin.isNullOrBlank() && !fixtureOrigin.isNullOrBlank(),
        )
        requireNotNull(runId)
        requireNotNull(backendOrigin)
        requireNotNull(fixtureOrigin)
        require(RUN_ID.matches(runId))

        val credentialStore = CredentialStore.create(context)
        credentialStore.readCurrentCredential()?.use {
            throw IllegalStateException("TASK25_COLD_START_CREDENTIAL_NOT_EMPTY")
        }
        val tokenCoordinator = TokenCoordinator()
        val refreshScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val clients = ApiClientFactory(
            isDebuggable = true,
            releaseHttpsOrigins = emptySet(),
            tokenCoordinator = tokenCoordinator,
            credentialStore = credentialStore,
            refreshScope = refreshScope,
        ).create(backendOrigin)
        try {
            val email = "task25-$runId@example.com"
            val password = runtimePassword(runId)
            val registration = clients.publicAuthApi.register(
                RegisterRequestDto(
                    username = "t25cold${runId.take(16)}",
                    email = email,
                    password = password,
                    nickname = null,
                ),
            )
            assertEquals(201, registration.code())
            val code = fixtureCode(fixtureOrigin, "verification", runId)
            val verified = clients.publicAuthApi.verifyEmail(
                VerifyEmailRequestDto(
                    email = email,
                    code = code,
                    deviceId = UUID.nameUUIDFromBytes("task25-cold-device-$runId".toByteArray()).toString(),
                    deviceName = "Task 25 physical cold start",
                ),
            )
            assertEquals(200, verified.code())
            val tokens = requireNotNull(verified.body())
            val refresh = tokens.refreshToken.toByteArray(Charsets.UTF_8)
            try {
                credentialStore.save(tokens.user.id, refresh)
            } finally {
                refresh.fill(0)
            }
        } finally {
            clients.close()
            refreshScope.cancel()
        }
    }

    @Test
    fun verifyAndCleanRealBackendPhysicalColdStart() = runBlocking {
        val arguments = InstrumentationRegistry.getArguments()
        assumeTrue(
            "Real cold-start verification requires the explicit Task 25 harness",
            arguments.getString("task25ColdStartVerify") == "true",
        )
        val application = context.applicationContext as AccountBookApplication
        val container = application.appContainer
        val dependencies = container.authUiDependencies()
        container.onAuthUiReady()
        val store = CredentialStore.create(context)
        val credential = requireNotNull(store.readCurrentCredential())
        val owner = credential.userId
        credential.close()
        val files = productionFiles()
        val location = files.resolve(owner)

        try {
            val state = withTimeout(30_000) {
                container.authState.first { candidate -> candidate === Authenticated }
            }
            assertSame(Authenticated, state)
            assertTrue(location.databaseFile.isFile)
            assertTrue(location.wrappedKeyFile.isFile)
            assertTrue(processAgeMillis() in 0..120_000)
        } finally {
            runCatching { dependencies.logoutCoordinator?.localOnlyLogout() }
            runCatching { dependencies.stateMachine.signOut() }
            store.readCurrentCredential()?.use { current ->
                val token = current.refreshTokenCopy()
                try {
                    store.invalidateIfMatches(current.userId, token)
                } finally {
                    token.fill(0)
                }
            }
            val manager = UserDatabaseManager.create(context)
            try {
                manager.close()
                manager.deleteClosedUserData(owner)
            } finally {
                manager.destroy()
            }
        }

        assertTrue(files.deletionTargets(owner).databaseFiles.none(File::exists))
        assertFalse(location.wrappedKeyFile.exists())
        assertFalse(location.wrappedKeyDirectory.exists())
        store.readCurrentCredential()?.use {
            throw AssertionError("TASK25_COLD_START_CREDENTIAL_REMAINS")
        }
        Unit
    }

    private fun installStrictMainThreadPolicy(
        applicationViolations: MutableList<String>,
        platformObservations: MutableList<String>,
    ): StrictMode.ThreadPolicy {
        check(Build.VERSION.SDK_INT >= 28) { "STRICT_MODE_LISTENER_UNAVAILABLE" }
        var previous: StrictMode.ThreadPolicy? = null
        instrumentation.runOnMainSync {
            previous = StrictMode.getThreadPolicy()
            StrictMode.setThreadPolicy(
                StrictMode.ThreadPolicy.Builder()
                    .detectDiskReads()
                    .detectDiskWrites()
                    .detectNetwork()
                    .penaltyListener(Executor { command -> command.run() }) { violation ->
                        val frames = violation.stackTrace
                            .filterNot { frame -> frame.className.startsWith("android.os.StrictMode") }
                            .take(MAX_REPORTED_VIOLATION_FRAMES)
                            .joinToString(separator = ">") { frame ->
                                "${frame.className}.${frame.methodName}"
                            }
                        val summary = "${violation.javaClass.simpleName}:$frames"
                        if (violation.stackTrace.any { frame -> frame.className.startsWith(APPLICATION_PACKAGE) }) {
                            applicationViolations += summary
                        } else {
                            platformObservations += summary
                        }
                    }
                    .build(),
            )
        }
        return requireNotNull(previous)
    }

    private fun productionFiles(): UserDatabaseFiles {
        val identity = DeviceIdentityStore.create(context).getOrCreate()
        return UserDatabaseFiles(
            databaseDirectory = requireNotNull(context.getDatabasePath("probe").parentFile),
            wrappedKeyDirectory = File(context.noBackupFilesDir, "security/database_keys"),
            installationIdentity = identity,
        )
    }

    private fun fixtureCode(origin: String, type: String, runId: String): String {
        val connection = URL("${origin.trimEnd('/')}/$type/$runId").openConnection() as HttpURLConnection
        return try {
            connection.connectTimeout = 5_000
            connection.readTimeout = 20_000
            connection.requestMethod = "GET"
            assertEquals(200, connection.responseCode)
            connection.inputStream.bufferedReader(Charsets.US_ASCII).use { it.readText() }.also { code ->
                assertTrue(CODE.matches(code))
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun runtimePassword(runId: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest("$runId:cold-start".toByteArray())
        return "T25!" + digest.take(12).joinToString("") { byte -> "%02x".format(byte) }
    }

    private fun processAgeMillis(): Long = SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime()

    private fun redactViolation(value: String): String = value.take(MAX_REPORTED_VIOLATION_LENGTH)

    private class SingleCredentialStore : RefreshCredentialStore {
        override fun readCurrentCredential(): RefreshCredential =
            RefreshCredential.create(CONTROLLED_USER, CONTROLLED_REFRESH)

        override fun read(expectedUserId: String): RefreshCredential? = null

        override fun compareAndRotate(
            expectedUserId: String,
            expectedRefreshToken: ByteArray,
            newRefreshToken: ByteArray,
        ): Boolean = false
    }

    private class TimedControlledRecovery(
        private val marks: PerformanceMarks,
    ) : SessionRefreshRecovery {
        var calls = 0

        override suspend fun recover(
            credential: RefreshCredential,
            preserveCredentialOnTransportFailure: Boolean,
            publish: suspend (AccessSession) -> AuthorizationSnapshot?,
        ): RefreshRecoveryResult {
            calls += 1
            marks.refreshStarted = SystemClock.elapsedRealtimeNanos()
            val session = AccessSession.create(
                canonicalUserId = credential.userId,
                accessToken = "task25-controlled-performance-access",
                generation = 0,
                sessionId = CONTROLLED_SESSION,
                accessTokenExpiresInSeconds = 900,
                refreshTokenExpiresInSeconds = 2_592_000,
            )
            marks.refreshCompleted = SystemClock.elapsedRealtimeNanos()
            val snapshot = requireNotNull(publish(session))
            marks.credentialPublished = SystemClock.elapsedRealtimeNanos()
            return RefreshRecovered(snapshot)
        }
    }

    private class PerformanceMarks {
        var bootstrapStarted = 0L
        var refreshStarted = 0L
        var refreshCompleted = 0L
        var databaseOpening = 0L
        var databasePublished = 0L
        var credentialPublished = 0L
        var bootstrapCompleted = 0L
        var componentVerified = 0L
        var activityStarted = 0L
        var activityFirstFrame = 0L

        fun requireOrderedAndFinite() {
            val values = listOf(
                bootstrapStarted,
                refreshStarted,
                refreshCompleted,
                databaseOpening,
                databasePublished,
                credentialPublished,
                bootstrapCompleted,
                componentVerified,
                activityStarted,
                activityFirstFrame,
            )
            assertTrue(values.all { it > 0L })
            assertTrue(values.zipWithNext().all { (left, right) -> right >= left })
        }

        fun safeSummary(processAgeMillis: Long, platformIoObservations: Int): String =
            "TASK25_PERF processAgeMs=$processAgeMillis " +
                "bootstrappingUs=${micros(bootstrapStarted, bootstrapCompleted)} " +
                "refreshUs=${micros(refreshStarted, refreshCompleted)} " +
                "sqlCipherOpenUs=${micros(databaseOpening, databasePublished)} " +
                "credentialPublicationUs=${micros(databasePublished, credentialPublished)} " +
                "componentVerificationUs=${micros(bootstrapCompleted, componentVerified)} " +
                "activityFirstFrameUs=${micros(activityStarted, activityFirstFrame)} " +
                "applicationMainThreadIoViolations=0 " +
                "platformMainThreadIoObservations=$platformIoObservations"

        private fun micros(start: Long, end: Long): Long = (end - start) / 1_000L
    }

    private companion object {
        const val CONTROLLED_USER = "2592501"
        const val CONTROLLED_INSTALLATION = "00000000-0000-4000-8000-000000000925"
        const val CONTROLLED_SESSION = "00000000-0000-4000-8000-000000000926"
        val CONTROLLED_REFRESH = "task25-controlled-performance-refresh".toByteArray()
        val RUN_ID = Regex("[0-9a-f]{20}")
        val CODE = Regex("[0-9]{6}")
        const val PERFORMANCE_STATUS_CODE = 2
        const val MAX_REPORTED_VIOLATION_FRAMES = 12
        const val MAX_REPORTED_VIOLATION_LENGTH = 800
        const val APPLICATION_PACKAGE = "com.example.account_book"
    }
}
