package com.example.account_book.auth

import com.example.account_book.data.user.ManagedUserDatabaseOpener
import com.example.account_book.data.user.ManagedUserDatabaseSession
import com.example.account_book.data.user.UserDatabase
import com.example.account_book.data.user.UserDatabaseFiles
import com.example.account_book.data.user.UserDatabaseLocation
import com.example.account_book.data.user.UserDatabaseManager
import com.example.account_book.network.client.SessionRefreshRecovery
import com.example.account_book.security.AtomicEncryptedFileStore
import com.example.account_book.security.CredentialStore
import com.example.account_book.security.DatabaseKeyProvider
import com.example.account_book.security.EncryptionPurpose
import com.example.account_book.security.InMemoryAesKeyProvider
import com.example.account_book.security.JvmAtomicFileOperations
import com.example.account_book.security.KeystoreAesGcm
import com.example.account_book.security.RefreshCredential
import com.example.account_book.security.RefreshCredentialStore
import com.example.account_book.security.SecurityAliases
import com.example.account_book.security.StoreFile
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.ByteBuffer
import java.nio.ByteOrder

class BootstrapCoordinatorTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun noCredentialSignsOutWithoutNetworkOrDatabase() = runTest {
        val fixture = fixture(credential = null, online = true)

        fixture.bootstrap.bootstrap()

        assertSame(SignedOut, fixture.auth.state.value)
        assertEquals(0, fixture.recovery.calls)
        assertEquals(0, fixture.sessions.openCount)
    }

    @Test
    fun offlineCredentialLocksWithoutRefreshOrDatabaseAndDestroysTheCopy() = runTest {
        val fixture = fixture(credential = RefreshCredential.create(USER_A, REFRESH_A.toByteArray()), online = false)

        fixture.bootstrap.bootstrap()

        assertSame(LockedOffline, fixture.auth.state.value)
        assertEquals(0, fixture.recovery.calls)
        assertEquals(0, fixture.sessions.openCount)
        assertEquals(
            "CREDENTIAL_DESTROYED",
            runCatching { fixture.store.lastCredential?.refreshTokenCopy() }.exceptionOrNull()?.message,
        )
    }

    @Test
    fun onlineRecoveryOpensOnlyTheMatchingOwnerAndPublishesAuthenticated() = runTest {
        val fixture = fixture(
            credential = RefreshCredential.create(USER_A, REFRESH_A.toByteArray()),
            online = true,
            recoverySession = session(USER_A, ACCESS_A),
        )

        fixture.bootstrap.bootstrap()

        assertSame(Authenticated, fixture.auth.state.value)
        assertEquals(1, fixture.recovery.calls)
        assertTrue(fixture.recovery.preserveTransportCredential)
        assertEquals(1, fixture.sessions.openCount)
        assertEquals(USER_A, fixture.tokens.authorizationSnapshot()?.canonicalUserId)
    }

    @Test
    fun wrongRefreshOwnerAndHardRefreshFailureNeverOpenDatabase() = runTest {
        val wrongOwner = fixture(
            credential = RefreshCredential.create(USER_A, REFRESH_A.toByteArray()),
            online = true,
            recoverySession = session(USER_B, ACCESS_B),
        )
        wrongOwner.bootstrap.bootstrap()
        assertSame(SignedOut, wrongOwner.auth.state.value)
        assertEquals(0, wrongOwner.sessions.openCount)
        assertNull(wrongOwner.tokens.authorizationSnapshot())

        val failed = fixture(
            credential = RefreshCredential.create(USER_A, REFRESH_A.toByteArray()),
            online = true,
            recoveryResult = ReauthenticationRequired,
        )
        failed.bootstrap.bootstrap()
        assertSame(SignedOut, failed.auth.state.value)
        assertEquals(0, failed.sessions.openCount)
    }

    @Test
    fun temporaryRefreshFailureLocksOfflineAndDoesNotOpenDatabase() = runTest {
        val fixture = fixture(
            credential = RefreshCredential.create(USER_A, REFRESH_A.toByteArray()),
            online = true,
            recoveryResult = RefreshTemporarilyUnavailable(17),
        )

        fixture.bootstrap.bootstrap()

        assertSame(LockedOffline, fixture.auth.state.value)
        assertEquals(0, fixture.sessions.openCount)
        assertNull(fixture.tokens.authorizationSnapshot())
    }

    @Test
    fun corruptCredentialDiscoveryIsFatalAndPreservesEncryptedFile() = runTest {
        val material = credentialMaterial()
        val malformed = byteArrayOf(1, 2, 3)
        material.files.write(StoreFile.REFRESH_CREDENTIAL, material.crypto.encrypt(material.spec, malformed))
        malformed.fill(0)
        val before = requireNotNull(material.files.read(StoreFile.REFRESH_CREDENTIAL))
        val fixture = fixture(store = material.store, credential = null, online = true)

        fixture.bootstrap.bootstrap()

        val after = requireNotNull(material.files.read(StoreFile.REFRESH_CREDENTIAL))
        assertSame(FatalLocalDataError, fixture.auth.state.value)
        assertArrayEquals(before, after)
        assertEquals(0, fixture.recovery.calls)
        assertEquals(0, fixture.sessions.openCount)
    }

    @Test
    fun currentCredentialDiscoveryValidatesOwnerAndSupportsDestructionWithoutLeaks() {
        val empty = credentialMaterial()
        assertNull(empty.store.readCurrentCredential())

        val valid = credentialMaterial()
        valid.store.save(USER_A, REFRESH_A.toByteArray())
        val credential = requireNotNull(valid.store.readCurrentCredential())
        val copy = credential.refreshTokenCopy()
        assertEquals(USER_A, credential.userId)
        assertArrayEquals(REFRESH_A.toByteArray(), copy)
        assertFalse(credential.toString().contains(USER_A))
        assertFalse(credential.toString().contains(REFRESH_A))
        credential.close()
        val destroyed = runCatching { credential.refreshTokenCopy() }.exceptionOrNull()
        assertEquals("CREDENTIAL_DESTROYED", destroyed?.message)
        assertFalse(destroyed.toString().contains(USER_A))
        assertFalse(destroyed.toString().contains(REFRESH_A))
        copy.fill(0)
        assertTrue(copy.all { it == 0.toByte() })
    }

    @Test
    fun nonCanonicalOwnerAndWrongKeyFailWithoutModifyingStoredCiphertext() {
        val material = credentialMaterial()
        val plaintext = encodedRecord(NON_CANONICAL_OWNER, REFRESH_A.toByteArray())
        material.files.write(StoreFile.REFRESH_CREDENTIAL, material.crypto.encrypt(material.spec, plaintext))
        plaintext.fill(0)
        val before = requireNotNull(material.files.read(StoreFile.REFRESH_CREDENTIAL))

        val ownerFailure = runCatching { material.store.readCurrentCredential() }.exceptionOrNull()
        assertTrue(ownerFailure != null)
        assertFalse(ownerFailure.toString().contains(NON_CANONICAL_OWNER))
        assertFalse(ownerFailure.toString().contains(REFRESH_A))
        assertArrayEquals(before, material.files.read(StoreFile.REFRESH_CREDENTIAL))

        val wrongKeyStore = CredentialStore(
            files = material.files,
            crypto = KeystoreAesGcm(InMemoryAesKeyProvider()),
            spec = material.spec,
        )
        val keyFailure = runCatching { wrongKeyStore.readCurrentCredential() }.exceptionOrNull()
        assertTrue(keyFailure != null)
        assertFalse(keyFailure.toString().contains(USER_A))
        assertFalse(keyFailure.toString().contains(REFRESH_A))
        assertArrayEquals(before, material.files.read(StoreFile.REFRESH_CREDENTIAL))
    }

    private fun fixture(
        credential: RefreshCredential?,
        online: Boolean,
        recoverySession: AccessSession? = null,
        recoveryResult: RefreshRecoveryResult? = null,
        store: RefreshCredentialStore? = null,
    ): Fixture {
        val sessions = FakeSessions()
        val manager = UserDatabaseManager(
            files = UserDatabaseFiles(
                databaseDirectory = temporaryFolder.newFolder(),
                wrappedKeyDirectory = temporaryFolder.newFolder(),
                installationIdentity = INSTALLATION_ID,
                databasePrefix = "account_book_test_task15_bootstrap_",
            ),
            keys = DatabaseKeyProvider { ByteArray(32) { 9 } },
            opener = sessions,
        )
        val tokens = TokenCoordinator()
        val auth = AuthCoordinator(tokens, manager)
        val fakeStore = if (store == null) FakeCurrentStore(credential) else null
        val credentialStore = store ?: requireNotNull(fakeStore)
        val recovery = FakeRecovery(recoverySession, recoveryResult)
        val bootstrap = BootstrapCoordinator(
            credentialStore = credentialStore,
            connectivityObserver = ConnectivityObserver { online },
            refreshRecovery = recovery,
            authCoordinator = auth,
        )
        return Fixture(bootstrap, auth, tokens, sessions, recovery, fakeStore ?: FakeCurrentStore(null))
    }

    private fun credentialMaterial(): CredentialMaterial {
        val files = AtomicEncryptedFileStore(temporaryFolder.newFolder(), JvmAtomicFileOperations())
        val crypto = KeystoreAesGcm(InMemoryAesKeyProvider())
        val spec = SecurityAliases.testSpec(EncryptionPurpose.REFRESH_CREDENTIAL, "task15_discovery")
        return CredentialMaterial(files, crypto, spec, CredentialStore(files, crypto, spec))
    }

    private fun encodedRecord(owner: String, token: ByteArray): ByteArray {
        val ownerBytes = owner.toByteArray(Charsets.UTF_8)
        return ByteBuffer.allocate(11 + ownerBytes.size + token.size)
            .order(ByteOrder.BIG_ENDIAN)
            .put(byteArrayOf(0x41, 0x42, 0x43, 0x52))
            .put(1.toByte())
            .putShort(ownerBytes.size.toShort())
            .putInt(token.size)
            .put(ownerBytes)
            .put(token)
            .array()
    }

    private fun session(userId: String, accessToken: String): AccessSession = AccessSession.create(
        canonicalUserId = userId,
        accessToken = accessToken,
        generation = 0,
        sessionId = if (userId == USER_A) SESSION_A else SESSION_B,
        accessTokenExpiresInSeconds = 900,
        refreshTokenExpiresInSeconds = 2_592_000,
    )

    private class FakeCurrentStore(
        private val credential: RefreshCredential?,
    ) : RefreshCredentialStore {
        var lastCredential: RefreshCredential? = null

        override fun readCurrentCredential(): RefreshCredential? = credential.also { lastCredential = it }
        override fun read(expectedUserId: String): RefreshCredential? = null
        override fun compareAndRotate(
            expectedUserId: String,
            expectedRefreshToken: ByteArray,
            newRefreshToken: ByteArray,
        ): Boolean = false
    }

    private class FakeRecovery(
        private val recoverySession: AccessSession?,
        private val fixedResult: RefreshRecoveryResult?,
    ) : SessionRefreshRecovery {
        var calls = 0
        var preserveTransportCredential = false

        override suspend fun recover(
            credential: RefreshCredential,
            preserveCredentialOnTransportFailure: Boolean,
            publish: suspend (AccessSession) -> AuthorizationSnapshot?,
        ): RefreshRecoveryResult {
            calls += 1
            preserveTransportCredential = preserveCredentialOnTransportFailure
            fixedResult?.let { return it }
            val session = requireNotNull(recoverySession)
            val snapshot = publish(session) ?: return ReauthenticationRequired
            return RefreshRecovered(snapshot)
        }
    }

    private class FakeSessions : ManagedUserDatabaseOpener {
        var openCount = 0

        override suspend fun open(
            location: UserDatabaseLocation,
            factoryPassphrase: ByteArray,
        ): ManagedUserDatabaseSession {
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
        val bootstrap: BootstrapCoordinator,
        val auth: AuthCoordinator,
        val tokens: TokenCoordinator,
        val sessions: FakeSessions,
        val recovery: FakeRecovery,
        val store: FakeCurrentStore,
    )

    private class CredentialMaterial(
        val files: AtomicEncryptedFileStore,
        val crypto: KeystoreAesGcm,
        val spec: com.example.account_book.security.SecurityMaterialSpec,
        val store: CredentialStore,
    )

    private companion object {
        const val INSTALLATION_ID = "00000000-0000-4000-8000-000000000260"
        const val USER_A = "00000000-0000-4000-8000-000000000261"
        const val USER_B = "00000000-0000-4000-8000-000000000262"
        const val SESSION_A = "00000000-0000-4000-8000-000000000263"
        const val SESSION_B = "00000000-0000-4000-8000-000000000264"
        const val ACCESS_A = "task15-bootstrap-access-a"
        const val ACCESS_B = "task15-bootstrap-access-b"
        const val REFRESH_A = "task15-bootstrap-refresh-a"
        const val NON_CANONICAL_OWNER = "A0000000-0000-4000-8000-000000000261"
    }
}
