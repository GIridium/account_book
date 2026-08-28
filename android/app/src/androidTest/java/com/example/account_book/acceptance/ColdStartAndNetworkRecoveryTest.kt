package com.example.account_book.acceptance

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.account_book.auth.AccessSession
import com.example.account_book.auth.AuthCoordinator
import com.example.account_book.auth.Authenticated
import com.example.account_book.auth.AuthorizationSnapshot
import com.example.account_book.auth.BootstrapCoordinator
import com.example.account_book.auth.ConnectivityObserver
import com.example.account_book.auth.LockedOffline
import com.example.account_book.auth.ReauthenticationRequired
import com.example.account_book.auth.RefreshRecovered
import com.example.account_book.auth.RefreshRecoveryResult
import com.example.account_book.auth.SignedOut
import com.example.account_book.auth.TokenCoordinator
import com.example.account_book.data.user.UserDatabaseInstrumentationRuntime
import com.example.account_book.data.user.UserDatabaseManager
import com.example.account_book.network.client.SessionRefreshRecovery
import com.example.account_book.security.RefreshCredential
import com.example.account_book.security.RefreshCredentialStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.KeyStore

@RunWith(AndroidJUnit4::class)
class ColdStartAndNetworkRecoveryTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun noCredentialColdStartHasNoRefreshAndNoUserDatabase() = runBlocking {
        val runtime = runtime()
        val store = MutableCredentialStore(null, null)
        val recovery = FakeRecovery(USER_A)
        val auth = AuthCoordinator(TokenCoordinator(), runtime.manager)

        try {
            BootstrapCoordinator(store, ConnectivityObserver { true }, recovery, auth).bootstrap()

            assertSame(SignedOut, auth.state.value)
            assertEquals(0, recovery.calls)
            assertEquals(0, auth.activeHandleCountForTest())
            assertFalse(runtime.location(USER_A).databaseFile.exists())
        } finally {
            auth.signOut()
            runtime.clearInstrumentationResources(setOf(USER_A))
            assertClean()
        }
    }

    @Test
    fun offlineCredentialStaysLockedUntilMatchingRecoveryThenOpensExactlyOneOwnerDatabase() = runBlocking {
        val runtime = runtime()
        val store = MutableCredentialStore(USER_A, REFRESH_BYTES)
        val offlineRecovery = FakeRecovery(USER_A)
        val offlineAuth = AuthCoordinator(TokenCoordinator(), runtime.manager)

        try {
            BootstrapCoordinator(store, ConnectivityObserver { false }, offlineRecovery, offlineAuth).bootstrap()
            assertSame(LockedOffline, offlineAuth.state.value)
            assertEquals(0, offlineRecovery.calls)
            assertEquals(0, offlineAuth.activeHandleCountForTest())
            assertFalse(runtime.location(USER_A).databaseFile.exists())

            val recoveredTokens = TokenCoordinator()
            val recoveredAuth = AuthCoordinator(recoveredTokens, runtime.manager)
            val matchingRecovery = FakeRecovery(USER_A)
            BootstrapCoordinator(store, ConnectivityObserver { true }, matchingRecovery, recoveredAuth).bootstrap()

            assertSame(Authenticated, recoveredAuth.state.value)
            assertEquals(1, matchingRecovery.calls)
            assertEquals(1, recoveredAuth.activeHandleCountForTest())
            assertEquals(USER_A, recoveredTokens.authorizationSnapshot()?.canonicalUserId)
            assertTrue(runtime.location(USER_A).databaseFile.isFile)
            recoveredAuth.signOut()
        } finally {
            offlineAuth.signOut()
            runtime.clearInstrumentationResources(setOf(USER_A))
            assertClean()
        }
    }

    @Test
    fun mismatchedRefreshOwnerNeverOpensOrOverwritesTheStoredOwner() = runBlocking {
        val runtime = runtime()
        val store = MutableCredentialStore(USER_A, REFRESH_BYTES)
        val recovery = FakeRecovery(USER_B)
        val tokens = TokenCoordinator()
        val auth = AuthCoordinator(tokens, runtime.manager)

        try {
            BootstrapCoordinator(store, ConnectivityObserver { true }, recovery, auth).bootstrap()

            assertSame(SignedOut, auth.state.value)
            assertEquals(1, recovery.calls)
            assertEquals(0, auth.activeHandleCountForTest())
            assertEquals(USER_A, store.owner)
            assertTrue(store.token!!.contentEquals(REFRESH_BYTES))
            assertFalse(runtime.location(USER_A).databaseFile.exists())
            assertFalse(runtime.location(USER_B).databaseFile.exists())
        } finally {
            auth.signOut()
            runtime.clearInstrumentationResources(setOf(USER_A, USER_B))
            assertClean()
        }
    }

    private fun runtime(): UserDatabaseInstrumentationRuntime {
        assertEquals(CUTOVER_PACKAGE, context.packageName)
        assertClean()
        return UserDatabaseManager.createForInstrumentation(context, INSTALLATION_ID)
    }

    private fun assertClean() {
        val databaseResources = context.getDatabasePath("probe").parentFile?.listFiles().orEmpty()
            .filter { it.name.startsWith(UserDatabaseInstrumentationRuntime.TEST_DATABASE_PREFIX) }
        assertEquals(emptyList<File>(), databaseResources)
        assertFalse(File(context.noBackupFilesDir, UserDatabaseInstrumentationRuntime.TEST_WRAPPED_KEY_DIRECTORY).exists())
        val aliases = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.aliases().toList()
            .filter { it.startsWith("account_book_test_task12_") }
        assertEquals(emptyList<String>(), aliases)
    }

    private class MutableCredentialStore(
        val owner: String?,
        val token: ByteArray?,
    ) : RefreshCredentialStore {
        override fun readCurrentCredential(): RefreshCredential? = owner?.let { currentOwner ->
            RefreshCredential.create(currentOwner, requireNotNull(token).copyOf())
        }

        override fun read(expectedUserId: String): RefreshCredential? = null

        override fun compareAndRotate(
            expectedUserId: String,
            expectedRefreshToken: ByteArray,
            newRefreshToken: ByteArray,
        ): Boolean = false
    }

    private class FakeRecovery(private val responseOwner: String) : SessionRefreshRecovery {
        var calls = 0

        override suspend fun recover(
            credential: RefreshCredential,
            preserveCredentialOnTransportFailure: Boolean,
            publish: suspend (AccessSession) -> AuthorizationSnapshot?,
        ): RefreshRecoveryResult {
            calls += 1
            val session = AccessSession.create(
                canonicalUserId = responseOwner,
                accessToken = "task24-controlled-access",
                generation = 0,
                sessionId = SESSION,
                accessTokenExpiresInSeconds = 900,
                refreshTokenExpiresInSeconds = 2_592_000,
            )
            val snapshot = publish(session) ?: return ReauthenticationRequired
            return RefreshRecovered(snapshot)
        }
    }

    private companion object {
        const val CUTOVER_PACKAGE = "com.example.account_book.cutover"
        const val INSTALLATION_ID = "00000000-0000-4000-8000-000000000510"
        const val USER_A = "00000000-0000-4000-8000-000000000511"
        const val USER_B = "00000000-0000-4000-8000-000000000512"
        const val SESSION = "00000000-0000-4000-8000-000000000513"
        val REFRESH_BYTES = "task24-controlled-refresh".toByteArray()
    }
}
