package com.example.account_book.security

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.security.Key
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

class KeystoreAesGcmTest {
    @Test
    fun purposeAliasAadAndCipherTypeCannotBeInterchanged() {
        val keys = InMemoryAesKeyProvider()
        val crypto = KeystoreAesGcm(keys)
        val refresh = SecurityAliases.testSpec(EncryptionPurpose.REFRESH_CREDENTIAL, "refresh")
        val database = SecurityAliases.testSpec(EncryptionPurpose.DATABASE_KEY, "database")
        val identity = SecurityAliases.testSpec(EncryptionPurpose.INSTALL_IDENTITY, "identity")
        val plaintext = "task09-secret-marker".toByteArray()

        val encrypted = crypto.encrypt(refresh, plaintext)

        assertArrayEquals(plaintext, crypto.decrypt(refresh, encrypted))
        assertStorageError(SecurityStorageError.PURPOSE_MISMATCH) { crypto.decrypt(database, encrypted) }
        assertStorageError(SecurityStorageError.PURPOSE_MISMATCH) { crypto.decrypt(identity, encrypted) }

        val wrongAlias = refresh.withTestAlias("account_book_test_wrong_alias")
        assertStorageError(SecurityStorageError.KEY_UNAVAILABLE) { crypto.decrypt(wrongAlias, encrypted) }
        assertFalse(keys.contains(wrongAlias.alias))

        val wrongAad = refresh.withTestAad("account-book/test/wrong-aad".toByteArray())
        assertStorageError(SecurityStorageError.CRYPTO_FAILURE) { crypto.decrypt(wrongAad, encrypted) }

        assertNotEquals(refresh.alias, database.alias)
        assertNotEquals(refresh.alias, identity.alias)
        assertNotEquals(refresh.cipherType, database.cipherType)
        assertNotEquals(refresh.cipherType, identity.cipherType)
        assertFalse(refresh.aadCopy().contentEquals(database.aadCopy()))
    }

    @Test
    fun encryptionUsesFreshIvAndStrictVersionedEnvelope() {
        val crypto = KeystoreAesGcm(InMemoryAesKeyProvider())
        val spec = SecurityAliases.testSpec(EncryptionPurpose.REFRESH_CREDENTIAL, "strict")
        val plaintext = "controlled-token-value".toByteArray()

        val first = crypto.encrypt(spec, plaintext)
        val second = crypto.encrypt(spec, plaintext)

        assertFalse(first.contentEquals(second))
        assertArrayEquals(plaintext, crypto.decrypt(spec, first))
        assertArrayEquals(plaintext, crypto.decrypt(spec, second))

        val tampered = first.copyOf().also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() }
        assertStorageError(SecurityStorageError.CRYPTO_FAILURE) { crypto.decrypt(spec, tampered) }
        assertStorageError(SecurityStorageError.INVALID_FORMAT) { crypto.decrypt(spec, first.copyOf(first.size - 1)) }
        assertStorageError(SecurityStorageError.INVALID_FORMAT) {
            crypto.decrypt(spec, first + byteArrayOf(0x55))
        }
        val wrongVersion = first.copyOf().also { it[5] = 0x7f }
        assertStorageError(SecurityStorageError.INVALID_FORMAT) { crypto.decrypt(spec, wrongVersion) }
        val oversized = first.copyOf().also {
            it[10] = 0x7f
            it[11] = 0x7f
            it[12] = 0x7f
            it[13] = 0x7f
        }
        assertStorageError(SecurityStorageError.INVALID_FORMAT) { crypto.decrypt(spec, oversized) }
    }

    @Test
    fun failuresExposeOnlyStableClassification() {
        val crypto = KeystoreAesGcm(InMemoryAesKeyProvider())
        val spec = SecurityAliases.testSpec(EncryptionPurpose.REFRESH_CREDENTIAL, "messages")
        val marker = "secret-token-alias-path-marker"
        val failure = captureFailure { crypto.decrypt(spec, marker.toByteArray()) }

        assertEquals(SecurityStorageError.INVALID_FORMAT.name, failure.message)
        assertFalse(failure.message.orEmpty().contains(marker))
        assertFalse(failure.message.orEmpty().contains(spec.alias))
        assertNull(failure.cause)
    }
}

internal class InMemoryAesKeyProvider : AesKeyProvider {
    private val keys = ConcurrentHashMap<String, SecretKey>()

    override fun getOrCreate(alias: String): SecretKey = keys.computeIfAbsent(alias) {
        KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    }

    override fun getExisting(alias: String): SecretKey? = keys[alias]

    override fun delete(alias: String) {
        keys.remove(alias)
    }

    fun contains(alias: String): Boolean = keys.containsKey(alias)
}

internal fun assertStorageError(expected: SecurityStorageError, block: () -> Unit) {
    val failure = captureFailure(block)
    assertEquals(expected, failure.error)
    assertEquals(expected.name, failure.message)
}

internal fun captureFailure(block: () -> Unit): SecurityStorageException =
    try {
        block()
        fail("Expected security storage failure")
        throw AssertionError("unreachable")
    } catch (failure: SecurityStorageException) {
        failure
    }
