package com.example.account_book.auth

import com.example.account_book.security.AtomicEncryptedFileStore
import com.example.account_book.security.CredentialStore
import com.example.account_book.security.EncryptionPurpose
import com.example.account_book.security.InMemoryAesKeyProvider
import com.example.account_book.security.JvmAtomicFileOperations
import com.example.account_book.security.KeystoreAesGcm
import com.example.account_book.security.SecurityAliases
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

class RefreshAtomicPublicationTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun oneAtomicSnapshotBindsIdentityGenerationAndAuthorizationWithoutTagSecrets() {
        val coordinator = TokenCoordinator()
        coordinator.replaceSession(session(USER_A, ACCESS_A))

        val snapshot = requireNotNull(coordinator.authorizationSnapshot())
        val tag = snapshot.requestTag()

        assertEquals(USER_A, snapshot.canonicalUserId)
        assertEquals(1, snapshot.generation)
        assertEquals(USER_A, tag.canonicalUserId)
        assertEquals(snapshot.generation, tag.generation)
        assertEquals(0, tag.replayCount)
        assertEquals(ACCESS_A, snapshot.accessToken())
        listOf(tag.toString(), snapshot.toString(), coordinator.toString(), IOException(tag.toString()).toString())
            .forEach { rendered ->
                assertFalse(rendered.contains(USER_A))
                assertFalse(rendered.contains(ACCESS_A))
                assertFalse(rendered.contains(REFRESH_A))
                assertFalse(rendered.contains(SESSION_A))
            }
    }

    @Test
    fun generationsAdvanceAndAnOldIdentityCannotPublishOverANewIdentity() {
        val coordinator = TokenCoordinator()
        coordinator.replaceSession(session(USER_A, ACCESS_A))
        val requestA = requireNotNull(coordinator.authorizationSnapshot()).requestTag()
        coordinator.replaceSession(session(USER_B, ACCESS_B))

        assertNull(coordinator.publishRefresh(requestA, session(USER_A, ACCESS_A_NEW)))
        val current = requireNotNull(coordinator.authorizationSnapshot())
        assertEquals(USER_B, current.canonicalUserId)
        assertEquals(ACCESS_B, current.accessToken())
        assertTrue(current.generation > requestA.generation)
        assertFalse(coordinator.clearIfCurrent(requestA))
        assertEquals(USER_B, coordinator.authorizationSnapshot()?.canonicalUserId)
    }

    @Test
    fun compareAndRotateRequiresExactOwnerAndConstantTimeTokenMatch() {
        val store = credentialStore()
        store.save(USER_A, REFRESH_A.toByteArray())

        assertFalse(
            store.compareAndRotate(
                expectedUserId = USER_B,
                expectedRefreshToken = REFRESH_A.toByteArray(),
                newRefreshToken = REFRESH_A_NEW.toByteArray(),
            ),
        )
        assertFalse(
            store.compareAndRotate(
                expectedUserId = USER_A,
                expectedRefreshToken = WRONG_REFRESH.toByteArray(),
                newRefreshToken = REFRESH_A_NEW.toByteArray(),
            ),
        )
        store.read(USER_A)!!.use { credential ->
            assertArrayEquals(REFRESH_A.toByteArray(), credential.refreshTokenCopy())
        }

        assertTrue(
            store.compareAndRotate(
                expectedUserId = USER_A,
                expectedRefreshToken = REFRESH_A.toByteArray(),
                newRefreshToken = REFRESH_A_NEW.toByteArray(),
            ),
        )
        store.read(USER_A)!!.use { credential ->
            assertArrayEquals(REFRESH_A_NEW.toByteArray(), credential.refreshTokenCopy())
        }
    }

    @Test
    fun conditionalInvalidationPreservesNewerSameUserAndOtherUserCredentials() {
        val store = credentialStore()
        store.save(USER_A, REFRESH_A_NEW.toByteArray())

        assertFalse(store.invalidateIfMatches(USER_A, REFRESH_A.toByteArray()))
        assertTrue(storedCredentialMatches(store, USER_A, REFRESH_A_NEW))

        store.save(USER_B, REFRESH_B.toByteArray())
        assertFalse(store.invalidateIfMatches(USER_A, REFRESH_B.toByteArray()))
        assertTrue(storedCredentialMatches(store, USER_B, REFRESH_B))
    }

    @Test
    fun conditionalInvalidationDeletesOnlyAnExactOwnerAndTokenMatch() {
        val store = credentialStore()
        store.save(USER_B, REFRESH_B.toByteArray())

        assertFalse(store.invalidateIfMatches(USER_B, WRONG_REFRESH.toByteArray()))
        assertTrue(store.invalidateIfMatches(USER_B, REFRESH_B.toByteArray()))
        assertNull(store.read(USER_B))
    }

    @Test
    fun refreshCredentialCopiesCanBeDestroyedAndNeverRenderTheirSecret() {
        val store = credentialStore()
        store.save(USER_A, REFRESH_A.toByteArray())
        val credential = requireNotNull(store.read(USER_A))
        val copy = credential.refreshTokenCopy()

        assertArrayEquals(REFRESH_A.toByteArray(), copy)
        assertFalse(credential.toString().contains(USER_A))
        assertFalse(credential.toString().contains(REFRESH_A))
        credential.destroy()
        val failure = runCatching { credential.refreshTokenCopy() }.exceptionOrNull()
        assertEquals("CREDENTIAL_DESTROYED", failure?.message)
        assertFalse(failure.toString().contains(USER_A))
        assertFalse(failure.toString().contains(REFRESH_A))
        copy.fill(0)
        assertTrue(copy.all { it == 0.toByte() })
    }

    private fun credentialStore(): CredentialStore {
        val files = AtomicEncryptedFileStore(temporaryFolder.newFolder(), JvmAtomicFileOperations())
        return CredentialStore(
            files = files,
            crypto = KeystoreAesGcm(InMemoryAesKeyProvider()),
            spec = SecurityAliases.testSpec(EncryptionPurpose.REFRESH_CREDENTIAL, "task14_atomic"),
        )
    }

    private fun storedCredentialMatches(store: CredentialStore, userId: String, expectedToken: String): Boolean {
        val expectedBytes = expectedToken.toByteArray()
        val actualBytes = store.read(userId)?.use { it.refreshTokenCopy() } ?: run {
            expectedBytes.fill(0)
            return false
        }
        return try {
            java.security.MessageDigest.isEqual(actualBytes, expectedBytes)
        } finally {
            actualBytes.fill(0)
            expectedBytes.fill(0)
        }
    }

    private fun session(userId: String, accessToken: String): AccessSession = AccessSession.create(
        canonicalUserId = userId,
        accessToken = accessToken,
        generation = 0,
        sessionId = if (userId == USER_A) SESSION_A else SESSION_B,
        accessTokenExpiresInSeconds = 900,
        refreshTokenExpiresInSeconds = 2_592_000,
    )

    private companion object {
        const val USER_A = "00000000-0000-4000-8000-000000000151"
        const val USER_B = "00000000-0000-4000-8000-000000000152"
        const val SESSION_A = "00000000-0000-4000-8000-000000000153"
        const val SESSION_B = "00000000-0000-4000-8000-000000000154"
        const val ACCESS_A = "task14-access-a-marker"
        const val ACCESS_A_NEW = "task14-access-a-new-marker"
        const val ACCESS_B = "task14-access-b-marker"
        const val REFRESH_A = "task14-refresh-a-marker"
        const val REFRESH_A_NEW = "task14-refresh-a-new-marker"
        const val REFRESH_B = "task14-refresh-b-marker"
        const val WRONG_REFRESH = "task14-wrong-refresh-marker"
    }
}
