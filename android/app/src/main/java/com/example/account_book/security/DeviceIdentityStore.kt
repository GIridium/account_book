package com.example.account_book.security

import android.content.Context
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.SecureRandom
import java.util.UUID

internal class DeviceIdentityStore(
    private val files: AtomicEncryptedFileStore,
    private val crypto: KeystoreAesGcm,
    private val spec: SecurityMaterialSpec = SecurityAliases.INSTALL_IDENTITY,
    private val secureRandom: SecureRandom = SecureRandom(),
) {
    fun getOrCreate(): String {
        val existing = files.read(StoreFile.DEVICE_IDENTITY)
        if (existing != null) {
            val plaintext = crypto.decrypt(spec, existing)
            return try {
                IdentityRecord.decode(plaintext)
            } finally {
                plaintext.fill(0)
            }
        }

        val identityBytes = ByteArray(16).also(secureRandom::nextBytes)
        identityBytes[6] = ((identityBytes[6].toInt() and 0x0f) or 0x40).toByte()
        identityBytes[8] = ((identityBytes[8].toInt() and 0x3f) or 0x80).toByte()
        val plaintext = IdentityRecord.encode(identityBytes)
        val identity = IdentityRecord.toUuid(identityBytes)
        identityBytes.fill(0)
        val ciphertext = try {
            crypto.encrypt(spec, plaintext)
        } finally {
            plaintext.fill(0)
        }
        files.write(StoreFile.DEVICE_IDENTITY, ciphertext)
        return identity
    }

    fun clear() {
        files.delete(StoreFile.DEVICE_IDENTITY)
    }

    companion object {
        fun create(context: Context): DeviceIdentityStore = DeviceIdentityStore(
            files = AtomicEncryptedFileStore.inNoBackupDirectory(context),
            crypto = KeystoreAesGcm(AndroidKeystoreKeyProvider()),
        )
    }
}

private object IdentityRecord {
    private val MAGIC = byteArrayOf(0x41, 0x42, 0x44, 0x49) // ABDI
    private const val VERSION = 1
    private const val IDENTITY_BYTES = 16
    private const val RECORD_BYTES = 4 + 1 + 1 + IDENTITY_BYTES

    fun encode(identity: ByteArray): ByteArray {
        if (identity.size != IDENTITY_BYTES) invalid()
        return ByteBuffer.allocate(RECORD_BYTES)
            .order(ByteOrder.BIG_ENDIAN)
            .put(MAGIC)
            .put(VERSION.toByte())
            .put(IDENTITY_BYTES.toByte())
            .put(identity)
            .array()
    }

    fun decode(record: ByteArray): String {
        if (record.size != RECORD_BYTES) invalid()
        val buffer = ByteBuffer.wrap(record).order(ByteOrder.BIG_ENDIAN)
        val magic = ByteArray(MAGIC.size).also(buffer::get)
        val version = buffer.get().toInt() and 0xff
        val identityLength = buffer.get().toInt() and 0xff
        if (!magic.contentEquals(MAGIC) || version != VERSION || identityLength != IDENTITY_BYTES) invalid()
        val identity = ByteArray(identityLength).also(buffer::get)
        if (buffer.hasRemaining()) invalid()
        return try {
            val uuid = UUID.fromString(toUuid(identity))
            if (uuid.version() != 4 || uuid.variant() != 2) invalid()
            uuid.toString()
        } finally {
            identity.fill(0)
        }
    }

    fun toUuid(identity: ByteArray): String {
        if (identity.size != IDENTITY_BYTES) invalid()
        val buffer = ByteBuffer.wrap(identity).order(ByteOrder.BIG_ENDIAN)
        return UUID(buffer.long, buffer.long).toString()
    }

    private fun invalid(): Nothing = throw SecurityStorageException(SecurityStorageError.INVALID_FORMAT)
}
