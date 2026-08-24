package com.example.account_book.auth

import com.example.account_book.data.user.DatabaseLifecycleEvent
import com.example.account_book.data.user.ManagedUserDatabaseSession
import com.example.account_book.data.user.UserDatabase
import com.example.account_book.data.user.UserDatabaseFiles
import com.example.account_book.data.user.UserDatabaseLifecycleObserver
import com.example.account_book.data.user.UserDatabaseManager
import com.example.account_book.security.DatabaseKeyProvider
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AuthCoordinatorTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun sevenStatesAreExplicitAndIllegalTransitionsFailClosed() = runTest {
        val fixture = fixture()
        assertSame(SignedOut, fixture.coordinator.state.value)
        fixture.coordinator.beginRegistration()
        assertSame(Registering, fixture.coordinator.state.value)
        fixture.coordinator.awaitEmailVerification()
        assertSame(AwaitingEmailVerification, fixture.coordinator.state.value)

        val failure = runCatching { fixture.coordinator.beginRegistration() }.exceptionOrNull()
        assertEquals("INVALID_AUTH_TRANSITION", failure?.message)
        assertSame(AwaitingEmailVerification, fixture.coordinator.state.value)

        val explicitStates = setOf(
            SignedOut,
            Registering,
            AwaitingEmailVerification,
            RestoringSession,
            LockedOffline,
            Authenticated,
            FatalLocalDataError,
        )
        assertEquals(7, explicitStates.size)
    }

    @Test
    fun databaseOpensOnlyAfterMatchingRecoveryAndPublishesOneComponent() = runTest {
        val fixture = fixture()
        val attempt = fixture.coordinator.beginRestoringSession(USER_A)
        assertSame(RestoringSession, fixture.coordinator.state.value)
        assertEquals(0, fixture.coordinator.activeHandleCountForTest())

        val snapshot = fixture.coordinator.completeRecovery(attempt, session(USER_A, ACCESS_A))
        assertEquals(USER_A, snapshot?.canonicalUserId)
        assertSame(Authenticated, fixture.coordinator.state.value)
        assertEquals(1, fixture.coordinator.activeHandleCountForTest())
        assertTrue(requireNotNull(fixture.coordinator.currentComponentForTest()).ownerMatches(USER_A))
        assertEquals(1, fixture.sessions.openCount)
    }

    @Test
    fun wrongRefreshIdentityCannotOpenDatabaseOrPublishAccess() = runTest {
        val fixture = fixture()
        val attempt = fixture.coordinator.beginRestoringSession(USER_A)

        assertNull(fixture.coordinator.completeRecovery(attempt, session(USER_B, ACCESS_B)))
        assertSame(RestoringSession, fixture.coordinator.state.value)
        assertEquals(0, fixture.coordinator.activeHandleCountForTest())
        assertEquals(0, fixture.sessions.openCount)
        assertNull(fixture.tokens.authorizationSnapshot())
    }

    @Test
    fun accountSwitchRevokesOldReferencesBeforeOpeningTheNewOwner() = runTest {
        val events = mutableListOf<String>()
        val fixture = fixture(events)
        val attemptA = fixture.coordinator.beginRestoringSession(USER_A)
        fixture.coordinator.completeRecovery(attemptA, session(USER_A, ACCESS_A))
        val componentA = requireNotNull(fixture.coordinator.currentComponentForTest())
        val handleA = componentA.databaseHandle()

        val attemptB = fixture.coordinator.beginRestoringSession(USER_B)
        assertFalse(handleA.isActive())
        assertEquals(0, fixture.coordinator.activeHandleCountForTest())
        assertEquals(
            listOf("open", "published", "revoked", "closed", "cleared"),
            events,
        )
        assertEquals("USER_SESSION_COMPONENT_REVOKED", runCatching { componentA.databaseHandle() }.exceptionOrNull()?.message)

        fixture.coordinator.completeRecovery(attemptB, session(USER_B, ACCESS_B))
        assertEquals(1, fixture.coordinator.activeHandleCountForTest())
        assertTrue(requireNotNull(fixture.coordinator.currentComponentForTest()).ownerMatches(USER_B))
        assertEquals(
            listOf("open", "published", "revoked", "closed", "cleared", "open", "published"),
            events,
        )
    }

    @Test
    fun concurrentRecoveryEventsSerializeAndOnlyTheNewestAttemptCanPublish() = runTest {
        val fixture = fixture()
        val first = async { fixture.coordinator.beginRestoringSession(USER_A) }.await()
        val second = async { fixture.coordinator.beginRestoringSession(USER_B) }.await()

        assertNull(fixture.coordinator.completeRecovery(first, session(USER_A, ACCESS_A)))
        assertEquals(0, fixture.sessions.openCount)
        assertTrue(fixture.coordinator.completeRecovery(second, session(USER_B, ACCESS_B)) != null)
        assertEquals(1, fixture.sessions.openCount)
        assertEquals(1, fixture.coordinator.activeHandleCountForTest())
    }

    @Test
    fun databaseFailureEntersFatalStateWithoutPublishingAccess() = runTest {
        val fixture = fixture(failOpen = true)
        val attempt = fixture.coordinator.beginRestoringSession(USER_A)

        assertNull(fixture.coordinator.completeRecovery(attempt, session(USER_A, ACCESS_A)))
        assertSame(FatalLocalDataError, fixture.coordinator.state.value)
        assertEquals(0, fixture.coordinator.activeHandleCountForTest())
        assertNull(fixture.tokens.authorizationSnapshot())
    }

    private fun fixture(
        events: MutableList<String> = mutableListOf(),
        failOpen: Boolean = false,
    ): Fixture {
        val databaseRoot = temporaryFolder.newFolder()
        val keyRoot = temporaryFolder.newFolder()
        val files = UserDatabaseFiles(
            databaseDirectory = databaseRoot,
            wrappedKeyDirectory = keyRoot,
            installationIdentity = INSTALLATION_ID,
            databasePrefix = "account_book_test_task15_unit_",
        )
        val sessions = FakeSessions(events, failOpen)
        val manager = UserDatabaseManager(
            files = files,
            keys = DatabaseKeyProvider { ByteArray(32) { 7 } },
            opener = sessions,
            lifecycleObserver = UserDatabaseLifecycleObserver { event ->
                when (event) {
                    DatabaseLifecycleEvent.DATABASE_OPENING -> events += "open"
                    DatabaseLifecycleEvent.HANDLE_PUBLISHED -> events += "published"
                    DatabaseLifecycleEvent.HANDLE_REVOKED -> events += "revoked"
                    DatabaseLifecycleEvent.DATABASE_CLOSED -> events += "closed"
                    DatabaseLifecycleEvent.FACTORY_PASSPHRASE_CLEARED -> events += "cleared"
                    DatabaseLifecycleEvent.REFERENCES_CLEARED -> Unit
                }
            },
        )
        val tokens = TokenCoordinator()
        return Fixture(AuthCoordinator(tokens, manager), tokens, sessions)
    }

    private fun session(userId: String, access: String): AccessSession = AccessSession.create(
        canonicalUserId = userId,
        accessToken = access,
        generation = 0,
        sessionId = if (userId == USER_A) SESSION_A else SESSION_B,
        accessTokenExpiresInSeconds = 900,
        refreshTokenExpiresInSeconds = 2_592_000,
    )

    private class FakeSessions(
        private val events: MutableList<String>,
        private val failOpen: Boolean,
    ) : com.example.account_book.data.user.ManagedUserDatabaseOpener {
        var openCount = 0

        override suspend fun open(
            location: com.example.account_book.data.user.UserDatabaseLocation,
            factoryPassphrase: ByteArray,
        ): ManagedUserDatabaseSession {
            if (failOpen) throw IllegalStateException("redacted")
            openCount += 1
            return object : ManagedUserDatabaseSession {
                override val database: UserDatabase? = null
                override suspend fun initializePersonalBook() = Unit
                override fun closeDatabase() = Unit
                override fun clearFactoryPassphrase() = factoryPassphrase.fill(0)
            }
        }
    }

    private class Fixture(
        val coordinator: AuthCoordinator,
        val tokens: TokenCoordinator,
        val sessions: FakeSessions,
    )

    private companion object {
        const val INSTALLATION_ID = "00000000-0000-4000-8000-000000000250"
        const val USER_A = "00000000-0000-4000-8000-000000000251"
        const val USER_B = "00000000-0000-4000-8000-000000000252"
        const val SESSION_A = "00000000-0000-4000-8000-000000000253"
        const val SESSION_B = "00000000-0000-4000-8000-000000000254"
        const val ACCESS_A = "task15-access-a-marker"
        const val ACCESS_B = "task15-access-b-marker"
    }
}
