package com.example.account_book.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal enum class SecurityStorageError {
    INVALID_FORMAT,
    PURPOSE_MISMATCH,
    KEY_UNAVAILABLE,
    CRYPTO_FAILURE,
    IO_FAILURE,
    PUBLISH_UNCERTAIN,
    OWNER_MISMATCH,
}

internal class SecurityStorageException(
    val error: SecurityStorageError,
) : Exception(error.name)

internal interface AesKeyProvider {
    fun getOrCreate(alias: String): SecretKey
    fun getExisting(alias: String): SecretKey?
    fun delete(alias: String)
}

internal class AndroidKeystoreKeyProvider : AesKeyProvider {
    override fun getOrCreate(alias: String): SecretKey {
        getExisting(alias)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val parameters = KeyGenParameterSpec.Builder(
            alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .setUserAuthenticationRequired(false)
            .setKeySize(256)
            .build()
        generator.init(parameters)
        return generator.generateKey()
    }

    override fun getExisting(alias: String): SecretKey? {
        val keyStore = keyStore()
        return (keyStore.getKey(alias, null) as? SecretKey)
    }

    override fun delete(alias: String) {
        val keyStore = keyStore()
        if (keyStore.containsAlias(alias)) keyStore.deleteEntry(alias)
    }

    fun contains(alias: String): Boolean = keyStore().containsAlias(alias)

    private fun keyStore(): KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
    }
}

internal class KeystoreAesGcm(
    private val keys: AesKeyProvider,
    private val secureRandom: SecureRandom = SecureRandom(),
) {
    fun encrypt(spec: SecurityMaterialSpec, plaintext: ByteArray): ByteArray {
        if (plaintext.size > MAX_PLAINTEXT_BYTES) throw SecurityStorageException(SecurityStorageError.INVALID_FORMAT)
        val key = try {
            keys.getOrCreate(spec.alias)
        } catch (_: Throwable) {
            throw SecurityStorageException(SecurityStorageError.KEY_UNAVAILABLE)
        }
        var generatedIv: ByteArray? = null
        val encrypted = try {
            Cipher.getInstance(TRANSFORMATION).run {
                // Android Keystore with randomized encryption rejects caller-provided encryption IVs.
                init(Cipher.ENCRYPT_MODE, key, secureRandom)
                generatedIv = iv?.copyOf()
                updateAAD(spec.aadCopy())
                doFinal(plaintext)
            }
        } catch (_: Throwable) {
            throw SecurityStorageException(SecurityStorageError.CRYPTO_FAILURE)
        }
        val iv = generatedIv
            ?.takeIf { it.size == IV_BYTES }
            ?: throw SecurityStorageException(SecurityStorageError.CRYPTO_FAILURE)
        return CipherEnvelope.encode(spec, iv, encrypted)
    }

    fun decrypt(spec: SecurityMaterialSpec, envelope: ByteArray): ByteArray {
        val parsed = CipherEnvelope.parse(spec, envelope)
        val key = try {
            keys.getExisting(spec.alias)
        } catch (_: Throwable) {
            throw SecurityStorageException(SecurityStorageError.KEY_UNAVAILABLE)
        } ?: throw SecurityStorageException(SecurityStorageError.KEY_UNAVAILABLE)
        return try {
            Cipher.getInstance(TRANSFORMATION).run {
                init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, parsed.iv))
                updateAAD(spec.aadCopy())
                doFinal(parsed.ciphertext)
            }
        } catch (_: Throwable) {
            throw SecurityStorageException(SecurityStorageError.CRYPTO_FAILURE)
        }
    }

    fun deleteKey(spec: SecurityMaterialSpec) {
        try {
            keys.delete(spec.alias)
        } catch (_: Throwable) {
            throw SecurityStorageException(SecurityStorageError.KEY_UNAVAILABLE)
        }
    }

    companion object {
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_BYTES = 12
        private const val TAG_BITS = 128
        private const val MAX_PLAINTEXT_BYTES = 1024 * 1024
    }
}

private object CipherEnvelope {
    private val MAGIC = byteArrayOf(0x41, 0x42, 0x45, 0x53) // ABES
    private const val VERSION = 1
    private const val HEADER_BYTES = 14
    private const val IV_BYTES = 12
    private const val TAG_BYTES = 16
    private const val MAX_CIPHERTEXT_BYTES = 1024 * 1024 + TAG_BYTES

    fun encode(spec: SecurityMaterialSpec, iv: ByteArray, ciphertext: ByteArray): ByteArray {
        if (iv.size != IV_BYTES || ciphertext.size !in TAG_BYTES..MAX_CIPHERTEXT_BYTES) {
            throw SecurityStorageException(SecurityStorageError.INVALID_FORMAT)
        }
        return ByteBuffer.allocate(HEADER_BYTES + iv.size + ciphertext.size)
            .order(ByteOrder.BIG_ENDIAN)
            .put(MAGIC)
            .put(spec.cipherType.toByte())
            .put(VERSION.toByte())
            .put(spec.purpose.wireId.toByte())
            .put(0)
            .putShort(iv.size.toShort())
            .putInt(ciphertext.size)
            .put(iv)
            .put(ciphertext)
            .array()
    }

    fun parse(spec: SecurityMaterialSpec, envelope: ByteArray): ParsedEnvelope {
        if (envelope.size < HEADER_BYTES || envelope.size > HEADER_BYTES + IV_BYTES + MAX_CIPHERTEXT_BYTES) {
            invalid()
        }
        val buffer = ByteBuffer.wrap(envelope).order(ByteOrder.BIG_ENDIAN)
        val magic = ByteArray(MAGIC.size).also(buffer::get)
        if (!magic.contentEquals(MAGIC)) invalid()
        val cipherType = buffer.get().toInt() and 0xff
        val version = buffer.get().toInt() and 0xff
        val purpose = buffer.get().toInt() and 0xff
        val reserved = buffer.get().toInt() and 0xff
        val ivLength = buffer.short.toInt() and 0xffff
        val ciphertextLength = buffer.int

        if (cipherType != spec.cipherType || purpose != spec.purpose.wireId) {
            throw SecurityStorageException(SecurityStorageError.PURPOSE_MISMATCH)
        }
        if (version != VERSION || reserved != 0 || ivLength != IV_BYTES) invalid()
        if (ciphertextLength !in TAG_BYTES..MAX_CIPHERTEXT_BYTES) invalid()
        if (buffer.remaining() != ivLength + ciphertextLength) invalid()

        val iv = ByteArray(ivLength).also(buffer::get)
        val ciphertext = ByteArray(ciphertextLength).also(buffer::get)
        if (buffer.hasRemaining()) invalid()
        return ParsedEnvelope(iv, ciphertext)
    }

    private fun invalid(): Nothing = throw SecurityStorageException(SecurityStorageError.INVALID_FORMAT)
}

private data class ParsedEnvelope(
    val iv: ByteArray,
    val ciphertext: ByteArray,
)
