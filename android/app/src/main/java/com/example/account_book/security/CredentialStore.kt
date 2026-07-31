package com.example.account_book.security

import android.content.Context
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.CodingErrorAction
import java.util.UUID

internal class RefreshCredential private constructor(
    val userId: String,
    refreshToken: ByteArray,
) {
    private val refreshTokenBytes = refreshToken.copyOf()

    fun refreshTokenCopy(): ByteArray = refreshTokenBytes.copyOf()

    companion object {
        fun create(userId: String, refreshToken: ByteArray): RefreshCredential =
            RefreshCredential(userId, refreshToken)
    }
}

internal class CredentialStore(
    private val files: AtomicEncryptedFileStore,
    private val crypto: KeystoreAesGcm,
    private val spec: SecurityMaterialSpec = SecurityAliases.REFRESH_CREDENTIAL,
) {
    fun save(userId: String, refreshToken: ByteArray) {
        publish(userId, refreshToken)
    }

    fun rotate(userId: String, newRefreshToken: ByteArray) {
        publish(userId, newRefreshToken)
    }

    fun read(expectedUserId: String): RefreshCredential? {
        validateUserId(expectedUserId)
        val ciphertext = files.read(StoreFile.REFRESH_CREDENTIAL) ?: return null
        val plaintext = crypto.decrypt(spec, ciphertext)
        return try {
            val credential = CredentialRecord.decode(plaintext)
            if (credential.userId != expectedUserId) {
                credential.token.fill(0)
                throw SecurityStorageException(SecurityStorageError.OWNER_MISMATCH)
            }
            RefreshCredential.create(credential.userId, credential.token).also {
                credential.token.fill(0)
            }
        } finally {
            plaintext.fill(0)
        }
    }

    fun clear() {
        files.delete(StoreFile.REFRESH_CREDENTIAL)
    }

    private fun publish(userId: String, refreshToken: ByteArray) {
        validateUserId(userId)
        if (refreshToken.isEmpty() || refreshToken.size > MAX_TOKEN_BYTES) {
            throw SecurityStorageException(SecurityStorageError.INVALID_FORMAT)
        }
        val tokenCopy = refreshToken.copyOf()
        val plaintext = CredentialRecord.encode(userId, tokenCopy)
        tokenCopy.fill(0)
        val ciphertext = try {
            crypto.encrypt(spec, plaintext)
        } finally {
            plaintext.fill(0)
        }
        files.write(StoreFile.REFRESH_CREDENTIAL, ciphertext)
    }

    private fun validateUserId(userId: String) {
        val parsed = try {
            UUID.fromString(userId)
        } catch (_: Throwable) {
            throw SecurityStorageException(SecurityStorageError.INVALID_FORMAT)
        }
        if (parsed.toString() != userId.lowercase()) {
            throw SecurityStorageException(SecurityStorageError.INVALID_FORMAT)
        }
    }

    companion object {
        private const val MAX_TOKEN_BYTES = 8 * 1024

        fun create(context: Context): CredentialStore = CredentialStore(
            files = AtomicEncryptedFileStore.inNoBackupDirectory(context),
            crypto = KeystoreAesGcm(AndroidKeystoreKeyProvider()),
        )
    }
}

private object CredentialRecord {
    private val MAGIC = byteArrayOf(0x41, 0x42, 0x43, 0x52) // ABCR
    private const val VERSION = 1
    private const val HEADER_BYTES = 11
    private const val MAX_USER_ID_BYTES = 128
    private const val MAX_TOKEN_BYTES = 8 * 1024

    fun encode(userId: String, token: ByteArray): ByteArray {
        val userBytes = userId.toByteArray(Charsets.UTF_8)
        if (userBytes.isEmpty() || userBytes.size > MAX_USER_ID_BYTES || token.isEmpty() || token.size > MAX_TOKEN_BYTES) {
            invalid()
        }
        return ByteBuffer.allocate(HEADER_BYTES + userBytes.size + token.size)
            .order(ByteOrder.BIG_ENDIAN)
            .put(MAGIC)
            .put(VERSION.toByte())
            .putShort(userBytes.size.toShort())
            .putInt(token.size)
            .put(userBytes)
            .put(token)
            .array()
    }

    fun decode(bytes: ByteArray): DecodedCredential {
        if (bytes.size < HEADER_BYTES || bytes.size > HEADER_BYTES + MAX_USER_ID_BYTES + MAX_TOKEN_BYTES) invalid()
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        val magic = ByteArray(MAGIC.size).also(buffer::get)
        if (!magic.contentEquals(MAGIC)) invalid()
        val version = buffer.get().toInt() and 0xff
        val userLength = buffer.short.toInt() and 0xffff
        val tokenLength = buffer.int
        if (version != VERSION || userLength !in 1..MAX_USER_ID_BYTES || tokenLength !in 1..MAX_TOKEN_BYTES) invalid()
        if (buffer.remaining() != userLength + tokenLength) invalid()
        val userBytes = ByteArray(userLength).also(buffer::get)
        val token = ByteArray(tokenLength).also(buffer::get)
        if (buffer.hasRemaining()) invalid()
        val userId = try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(userBytes))
                .toString()
        } catch (_: Throwable) {
            token.fill(0)
            invalid()
        }
        return DecodedCredential(userId, token)
    }

    private fun invalid(): Nothing = throw SecurityStorageException(SecurityStorageError.INVALID_FORMAT)
}

private data class DecodedCredential(
    val userId: String,
    val token: ByteArray,
)
