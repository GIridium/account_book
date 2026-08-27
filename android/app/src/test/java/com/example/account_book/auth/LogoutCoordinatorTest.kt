package com.example.account_book.auth

import com.example.account_book.data.user.ManagedUserDatabaseOpener
import com.example.account_book.data.user.ManagedUserDatabaseSession
import com.example.account_book.data.user.UserDatabase
import com.example.account_book.data.user.UserDatabaseFiles
import com.example.account_book.data.user.UserDatabaseLocation
import com.example.account_book.data.user.UserDatabaseManager
import com.example.account_book.network.api.ProtectedAuthApi
import com.example.account_book.network.model.v5.AuthTokenResponseDto
import com.example.account_book.network.model.v5.ChangePasswordRequestDto
import com.example.account_book.network.model.v5.UserResponseDto
import com.example.account_book.security.DatabaseKeyProvider
import com.example.account_book.security.RefreshCredential
import com.example.account_book.security.RefreshCredentialStore
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import retrofit2.Response
import java.security.MessageDigest

class LogoutCoordinatorTest {
    @get:Rule val temporaryFolder = TemporaryFolder()

    @Test
    fun currentDeviceSuccessAndUnknownBothExitLocallyWithoutDeletingDatabase() = runTest {
        listOf(204, 503).forEach { code ->
            val fixture = fixture(logoutCode = code)
            val databaseFile = fixture.location.databaseFile.apply { parentFile?.mkdirs(); writeText("retained") }

            val result = fixture.logout.logoutCurrentDevice()

            assertTrue(result is AccountActionResult.CurrentDeviceSignedOut)
            assertEquals(code == 204, (result as AccountActionResult.CurrentDeviceSignedOut).serverRevocationConfirmed)
            assertSame(SignedOut, fixture.auth.state.value)
            assertNull(fixture.tokens.authorizationSnapshot())
            assertFalse(fixture.credentials.present)
            assertTrue(databaseFile.exists())
        }
    }

    @Test
    fun allDevicesRequiresOnlineExplicitSuccessAndOtherwisePreservesLocalState() = runTest {
        val offline = fixture(online = false)
        assertSame(AccountActionResult.OfflineRejected, offline.logout.logoutAllDevices())
        assertSame(Authenticated, offline.auth.state.value)
        assertTrue(offline.credentials.present)
        assertEquals(0, offline.api.logoutAllCalls)

        val failed = fixture(logoutAllCode = 503)
        assertSame(AccountActionResult.RemoteRejected, failed.logout.logoutAllDevices())
        assertSame(Authenticated, failed.auth.state.value)
        assertTrue(failed.credentials.present)

        val success = fixture(logoutAllCode = 204)
        assertSame(AccountActionResult.AllDevicesSignedOut, success.logout.logoutAllDevices())
        assertSame(SignedOut, success.auth.state.value)
        assertFalse(success.credentials.present)
    }

    @Test
    fun offlineLockRetainsCredentialWhileLocalOnlyLogoutConditionallyClearsIt() = runTest {
        val locked = fixture(online = false)
        assertSame(AccountActionResult.Locked, locked.logout.lockOffline())
        assertSame(LockedOffline, locked.auth.state.value)
        assertTrue(locked.credentials.present)
        assertNull(locked.tokens.authorizationSnapshot())

        assertSame(AccountActionResult.LocalOnlySignedOut, locked.logout.localOnlyLogout())
        assertSame(SignedOut, locked.auth.state.value)
        assertFalse(locked.credentials.present)
    }

    @Test
    fun concurrentRepeatedCurrentLogoutCallsRemoteOnlyOnce() = runTest {
        val fixture = fixture()
        val results = listOf(
            async { fixture.logout.logoutCurrentDevice() },
            async { fixture.logout.logoutCurrentDevice() },
        ).awaitAll()

        assertEquals(1, fixture.api.logoutCalls)
        assertEquals(1, results.count { it is AccountActionResult.CurrentDeviceSignedOut })
        assertEquals(1, results.count { it === AccountActionResult.SessionChanged })
    }

    @Test
    fun delayedAccountAResponseCannotExitOrClearAccountB() = runTest {
        val release = CompletableDeferred<Unit>()
        val fixture = fixture(logoutRelease = release)
        val delayed = async { fixture.logout.logoutCurrentDevice() }
        fixture.api.logoutStarted.await()

        fixture.credentials.replace(USER_B, TOKEN_B.toByteArray())
        val attemptB = fixture.auth.beginRestoringSession(USER_B)
        fixture.auth.completeRecovery(attemptB, session(USER_B))
        release.complete(Unit)

        assertSame(AccountActionResult.SessionChanged, delayed.await())
        assertSame(Authenticated, fixture.auth.state.value)
        assertEquals(USER_B, fixture.tokens.authorizationSnapshot()?.canonicalUserId)
        fixture.credentials.readCurrentCredential()!!.use { assertEquals(USER_B, it.userId) }
    }

    @Test
    fun bindingAndResultsNeverRenderOwnerOrCredentialMaterial() = runTest {
        val fixture = fixture()
        val binding = fixture.auth.captureAccountBinding()
        val rendered = listOf(binding, fixture.logout.logoutCurrentDevice()).joinToString()
        assertFalse(rendered.contains(USER_A))
        assertFalse(rendered.contains(TOKEN_MARKER))
    }

    private suspend fun fixture(
        online: Boolean = true,
        logoutCode: Int = 204,
        logoutAllCode: Int = 204,
        logoutRelease: CompletableDeferred<Unit>? = null,
    ): Fixture {
        val root = temporaryFolder.newFolder()
        val files = UserDatabaseFiles(
            java.io.File(root, "databases"),
            java.io.File(root, "keys"),
            INSTALLATION_ID,
            "account_book_test_task23_unit_",
        )
        val opener = FakeOpener()
        val manager = UserDatabaseManager(files, DatabaseKeyProvider { ByteArray(32) { 7 } }, opener)
        val tokens = TokenCoordinator()
        val auth = AuthCoordinator(tokens, manager)
        val attempt = auth.beginRestoringSession(USER_A)
        auth.completeRecovery(attempt, session())
        val credentials = FakeCredentials(USER_A, TOKEN_MARKER.toByteArray())
        val api = FakeProtectedAuthApi(logoutCode, logoutAllCode, logoutRelease)
        val logout = LogoutCoordinator(
            protectedAuthApi = api,
            credentialStore = credentials,
            authCoordinator = auth,
            connectivity = ConnectivityObserver { online },
            rebootstrap = {},
        )
        return Fixture(logout, auth, tokens, credentials, api, files.resolve(USER_A))
    }

    private fun session(userId: String = USER_A) = AccessSession.create(
        userId,
        if (userId == USER_A) "task23-access-marker" else "task23-access-b-marker",
        0,
        if (userId == USER_A) SESSION_A else SESSION_B,
        900,
        2_592_000,
    )

    private class FakeOpener : ManagedUserDatabaseOpener {
        override suspend fun open(location: UserDatabaseLocation, factoryPassphrase: ByteArray): ManagedUserDatabaseSession =
            object : ManagedUserDatabaseSession {
                override val database: UserDatabase? = null
                override suspend fun initializePersonalBook() = Unit
                override fun closeDatabase() = Unit
                override fun clearFactoryPassphrase() = factoryPassphrase.fill(0)
            }
    }

    private class FakeCredentials(userId: String, token: ByteArray) : RefreshCredentialStore {
        private var owner: String? = userId
        private var value: ByteArray? = token.copyOf()
        val present get() = value != null
        fun replace(userId: String, token: ByteArray) {
            value?.fill(0)
            owner = userId
            value = token.copyOf()
        }
        override fun readCurrentCredential(): RefreshCredential? = value?.let { RefreshCredential.create(checkNotNull(owner), it) }
        override fun read(expectedUserId: String): RefreshCredential? =
            if (owner == expectedUserId) readCurrentCredential() else null
        override fun compareAndRotate(expectedUserId: String, expectedRefreshToken: ByteArray, newRefreshToken: ByteArray): Boolean = false
        override fun invalidateIfMatches(expectedUserId: String, expectedRefreshToken: ByteArray): Boolean {
            val current = value ?: return false
            if (owner != expectedUserId || !MessageDigest.isEqual(current, expectedRefreshToken)) return false
            current.fill(0)
            value = null
            owner = null
            return true
        }
        override fun invalidateIfOwnedBy(expectedUserId: String): Boolean = false
        override fun toString() = "FakeCredentials(redacted)"
    }

    private class FakeProtectedAuthApi(
        private val logoutCode: Int,
        private val logoutAllCode: Int,
        private val logoutRelease: CompletableDeferred<Unit>?,
    ) : ProtectedAuthApi {
        var logoutCalls = 0
        var logoutAllCalls = 0
        val logoutStarted = CompletableDeferred<Unit>()
        override suspend fun me(): Response<UserResponseDto> = error("UNUSED")
        override suspend fun logout(): Response<Unit> {
            logoutCalls += 1
            logoutStarted.complete(Unit)
            logoutRelease?.await()
            if (logoutCode != 204) throw java.io.IOException("CONTROLLED_NETWORK_FAILURE")
            return Response.success<Unit>(204, null as Unit?)
        }
        override suspend fun logoutAll(): Response<Unit> {
            logoutAllCalls += 1
            if (logoutAllCode != 204) throw java.io.IOException("CONTROLLED_NETWORK_FAILURE")
            return Response.success<Unit>(204, null as Unit?)
        }
        override suspend fun changePassword(request: ChangePasswordRequestDto): Response<AuthTokenResponseDto> = error("UNUSED")
        override fun toString() = "FakeProtectedAuthApi(redacted)"
    }

    private class Fixture(
        val logout: LogoutCoordinator,
        val auth: AuthCoordinator,
        val tokens: TokenCoordinator,
        val credentials: FakeCredentials,
        val api: FakeProtectedAuthApi,
        val location: UserDatabaseLocation,
    )

    private companion object {
        const val INSTALLATION_ID = "00000000-0000-4000-8000-000000002300"
        const val USER_A = "00000000-0000-4000-8000-000000002301"
        const val USER_B = "00000000-0000-4000-8000-000000002304"
        const val SESSION_A = "00000000-0000-4000-8000-000000002302"
        const val SESSION_B = "00000000-0000-4000-8000-000000002303"
        const val TOKEN_MARKER = "task23-refresh-marker"
        const val TOKEN_B = "task23-refresh-b-marker"
    }
}
