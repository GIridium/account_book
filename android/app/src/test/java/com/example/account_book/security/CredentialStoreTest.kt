package com.example.account_book.security

import com.example.account_book.auth.requireCanonicalUserId
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.ByteBuffer
import java.nio.ByteOrder

class CredentialStoreTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun canonicalDecimalUserIdentityAcceptsOnlyTheBackendLongContract() {
        listOf("1", "123", Long.MAX_VALUE.toString()).forEach(::requireCanonicalUserId)
        listOf(
            "",
            "0",
            "01",
            "+1",
            "-1",
            " 1",
            "1 ",
            "1.0",
            "1e1",
            "１２３",
            "9223372036854775808",
        ).forEach { candidate ->
            assertTrue(runCatching { requireCanonicalUserId(candidate) }.isFailure)
        }
    }

    @Test
    fun savesReadsRotatesAndClearsOnlyOwnedRefreshCredential() {
        val components = components()
        val userId = "2509001"
        val first = "refresh-token-first".toByteArray()
        val second = "refresh-token-second".toByteArray()

        components.credentials.save(userId, first)
        first.fill(0)
        val loaded = components.credentials.read(userId)!!
        assertArrayEquals("refresh-token-first".toByteArray(), loaded.refreshTokenCopy())
        val leakedCopy = loaded.refreshTokenCopy().also { it.fill(0) }
        assertFalse(leakedCopy.contentEquals(loaded.refreshTokenCopy()))

        components.credentials.rotate(userId, second)
        second.fill(0)
        assertArrayEquals("refresh-token-second".toByteArray(), components.credentials.read(userId)!!.refreshTokenCopy())
        assertStorageError(SecurityStorageError.OWNER_MISMATCH) {
            components.credentials.read("2509002")
        }

        components.files.write(StoreFile.DEVICE_IDENTITY, byteArrayOf(9))
        components.credentials.clear()
        assertNull(components.credentials.read(userId))
        assertTrue(components.files.exists(StoreFile.DEVICE_IDENTITY))
    }

    @Test
    fun failedRotationNeverReportsSuccessOrReplacesOldCiphertext() {
        val root = temporaryFolder.newFolder("rotation")
        val keys = InMemoryAesKeyProvider()
        val crypto = KeystoreAesGcm(keys)
        val goodFiles = AtomicEncryptedFileStore(root, JvmAtomicFileOperations())
        val spec = SecurityAliases.testSpec(EncryptionPurpose.REFRESH_CREDENTIAL, "rotation")
        val good = CredentialStore(goodFiles, crypto, spec)
        val userId = "2509003"
        good.save(userId, "old-refresh".toByteArray())
        val oldCiphertext = goodFiles.read(StoreFile.REFRESH_CREDENTIAL)!!.copyOf()
        val failingFiles = AtomicEncryptedFileStore(
            root,
            JvmAtomicFileOperations(),
            ThrowAtStage(AtomicWriteStage.BEFORE_REPLACE),
        )
        val failing = CredentialStore(failingFiles, crypto, spec)

        assertStorageError(SecurityStorageError.IO_FAILURE) {
            failing.rotate(userId, "new-refresh".toByteArray())
        }

        assertArrayEquals(oldCiphertext, goodFiles.read(StoreFile.REFRESH_CREDENTIAL))
        assertArrayEquals("old-refresh".toByteArray(), good.read(userId)!!.refreshTokenCopy())
    }

    @Test
    fun malformedOrWrongPurposeCredentialFailsWithoutOverwritingCiphertext() {
        val components = components()
        val userId = "2509004"
        components.credentials.save(userId, "credential-marker".toByteArray())
        val original = components.files.read(StoreFile.REFRESH_CREDENTIAL)!!.copyOf()
        val tampered = original.copyOf().also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() }
        components.files.write(StoreFile.REFRESH_CREDENTIAL, tampered)

        assertStorageError(SecurityStorageError.CRYPTO_FAILURE) { components.credentials.read(userId) }
        assertArrayEquals(tampered, components.files.read(StoreFile.REFRESH_CREDENTIAL))
    }

    @Test
    fun legacyUuidOwnerRecordFailsClosedWithoutDeletingOrReplacingTheCiphertext() {
        val components = components()
        val plaintext = legacyCredentialRecord(
            "00000000-0000-4000-8000-000000000009",
            "controlled-legacy-refresh".toByteArray(),
        )
        val ciphertext = try {
            components.crypto.encrypt(components.spec, plaintext)
        } finally {
            plaintext.fill(0)
        }
        components.files.write(StoreFile.REFRESH_CREDENTIAL, ciphertext)
        val original = components.files.read(StoreFile.REFRESH_CREDENTIAL)!!.copyOf()

        assertStorageError(SecurityStorageError.INVALID_FORMAT) {
            components.credentials.readCurrentCredential()
        }
        assertArrayEquals(original, components.files.read(StoreFile.REFRESH_CREDENTIAL))
    }

    private fun components(): Components {
        val root = temporaryFolder.newFolder()
        val files = AtomicEncryptedFileStore(root, JvmAtomicFileOperations())
        val crypto = KeystoreAesGcm(InMemoryAesKeyProvider())
        val spec = SecurityAliases.testSpec(EncryptionPurpose.REFRESH_CREDENTIAL, "credential")
        return Components(files, crypto, spec, CredentialStore(files, crypto, spec))
    }

    private data class Components(
        val files: AtomicEncryptedFileStore,
        val crypto: KeystoreAesGcm,
        val spec: SecurityMaterialSpec,
        val credentials: CredentialStore,
    )

    private fun legacyCredentialRecord(userId: String, token: ByteArray): ByteArray {
        val userBytes = userId.toByteArray(Charsets.UTF_8)
        return ByteBuffer.allocate(11 + userBytes.size + token.size)
            .order(ByteOrder.BIG_ENDIAN)
            .put(byteArrayOf(0x41, 0x42, 0x43, 0x52))
            .put(1)
            .putShort(userBytes.size.toShort())
            .putInt(token.size)
            .put(userBytes)
            .put(token)
            .array()
    }
}
