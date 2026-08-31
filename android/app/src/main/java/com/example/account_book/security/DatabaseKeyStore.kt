package com.example.account_book.security

import com.example.account_book.auth.requireCanonicalUserId
import com.example.account_book.data.user.UserDatabaseLocation
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.SecureRandom

internal fun interface DatabaseKeyProvider {
    fun loadOrCreate(location: UserDatabaseLocation): ByteArray
}

internal fun interface DatabaseKeyDeletion {
    fun deleteRecord(location: UserDatabaseLocation)
}

internal fun interface DatabaseKeyFileStoreFactory {
    fun create(location: UserDatabaseLocation): AtomicEncryptedFileStore
}

internal class DatabaseKeyStore(
    private val files: DatabaseKeyFileStoreFactory,
    private val crypto: KeystoreAesGcm,
    private val spec: SecurityMaterialSpec = SecurityAliases.DATABASE_KEY,
    private val secureRandom: SecureRandom = SecureRandom(),
) : DatabaseKeyProvider, DatabaseKeyDeletion {
    init {
        SecurityAliases.requireDatabaseKeyPurpose(spec)
    }

    override fun loadOrCreate(location: UserDatabaseLocation): ByteArray {
        val store = files.create(location)
        val existingEnvelope = store.read(StoreFile.DATABASE_KEY_MATERIAL)
        if (existingEnvelope != null) return unwrap(location, existingEnvelope)
        if (location.databaseFile.exists()) throw SecurityStorageException(SecurityStorageError.KEY_UNAVAILABLE)

        val databaseKey = ByteArray(DATABASE_KEY_BYTES).also(secureRandom::nextBytes)
        var published = false
        try {
            val plaintext = DatabaseKeyRecordCodec.encode(location, databaseKey)
            val envelope = try {
                crypto.encrypt(spec, plaintext)
            } finally {
                plaintext.fill(0)
            }
            store.write(StoreFile.DATABASE_KEY_MATERIAL, envelope)
            published = true
            return databaseKey
        } finally {
            if (!published) databaseKey.fill(0)
        }
    }

    override fun deleteRecord(location: UserDatabaseLocation) {
        files.create(location).delete(StoreFile.DATABASE_KEY_MATERIAL)
    }

    private fun unwrap(location: UserDatabaseLocation, envelope: ByteArray): ByteArray {
        val plaintext = crypto.decrypt(spec, envelope)
        return try {
            val record = DatabaseKeyRecordCodec.decode(plaintext)
            if (record.canonicalUserId != location.canonicalUserId || record.ownerKey != location.ownerKey) {
                record.databaseKey.fill(0)
                throw SecurityStorageException(SecurityStorageError.OWNER_MISMATCH)
            }
            record.databaseKey
        } finally {
            plaintext.fill(0)
        }
    }

    companion object {
        const val DATABASE_KEY_BYTES = 32
    }
}

internal object DatabaseKeyRecordCodec {
    private val MAGIC = byteArrayOf(0x41, 0x42, 0x44, 0x4b) // ABDK
    private const val VERSION = 1
    private const val PURPOSE_DATABASE_KEY = 2
    private const val HEADER_BYTES = 12
    private const val MAX_USER_ID_BYTES = 19
    private const val OWNER_KEY_BYTES = 64
    private const val DATABASE_KEY_BYTES = 32
    private val OWNER_PATTERN = Regex("[0-9a-f]{64}")

    fun encode(location: UserDatabaseLocation, databaseKey: ByteArray): ByteArray {
        val userBytes = location.canonicalUserId.toByteArray(Charsets.US_ASCII)
        val ownerBytes = location.ownerKey.toByteArray(Charsets.US_ASCII)
        if (userBytes.size !in 1..MAX_USER_ID_BYTES || ownerBytes.size != OWNER_KEY_BYTES ||
            !OWNER_PATTERN.matches(location.ownerKey) || databaseKey.size != DATABASE_KEY_BYTES
        ) {
            invalid()
        }
        requireValidUserId(location.canonicalUserId)
        return ByteBuffer.allocate(HEADER_BYTES + userBytes.size + ownerBytes.size + databaseKey.size)
            .order(ByteOrder.BIG_ENDIAN)
            .put(MAGIC)
            .put(VERSION.toByte())
            .put(PURPOSE_DATABASE_KEY.toByte())
            .putShort(userBytes.size.toShort())
            .putShort(ownerBytes.size.toShort())
            .putShort(databaseKey.size.toShort())
            .put(userBytes)
            .put(ownerBytes)
            .put(databaseKey)
            .array()
    }

    fun decode(bytes: ByteArray): DatabaseKeyRecord {
        val minimumBytes = HEADER_BYTES + 1 + OWNER_KEY_BYTES + DATABASE_KEY_BYTES
        val maximumBytes = HEADER_BYTES + MAX_USER_ID_BYTES + OWNER_KEY_BYTES + DATABASE_KEY_BYTES
        if (bytes.size !in minimumBytes..maximumBytes) invalid()
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        val magic = ByteArray(MAGIC.size).also(buffer::get)
        val version = buffer.get().toInt() and 0xff
        val purpose = buffer.get().toInt() and 0xff
        val userLength = buffer.short.toInt() and 0xffff
        val ownerLength = buffer.short.toInt() and 0xffff
        val keyLength = buffer.short.toInt() and 0xffff
        if (!magic.contentEquals(MAGIC) || version != VERSION) invalid()
        if (purpose != PURPOSE_DATABASE_KEY) throw SecurityStorageException(SecurityStorageError.PURPOSE_MISMATCH)
        if (userLength !in 1..MAX_USER_ID_BYTES || ownerLength != OWNER_KEY_BYTES || keyLength != DATABASE_KEY_BYTES) invalid()
        if (buffer.remaining() != userLength + ownerLength + keyLength) invalid()
        val userId = ByteArray(userLength).also(buffer::get).toString(Charsets.US_ASCII)
        val ownerKey = ByteArray(ownerLength).also(buffer::get).toString(Charsets.US_ASCII)
        val databaseKey = ByteArray(keyLength).also(buffer::get)
        if (buffer.hasRemaining() || !OWNER_PATTERN.matches(ownerKey)) {
            databaseKey.fill(0)
            invalid()
        }
        try {
            requireValidUserId(userId)
        } catch (failure: SecurityStorageException) {
            databaseKey.fill(0)
            throw failure
        }
        return DatabaseKeyRecord(userId, ownerKey, databaseKey)
    }

    private fun requireValidUserId(userId: String) {
        try {
            requireCanonicalUserId(userId)
        } catch (_: Throwable) {
            invalid()
        }
    }

    private fun invalid(): Nothing = throw SecurityStorageException(SecurityStorageError.INVALID_FORMAT)
}

internal data class DatabaseKeyRecord(
    val canonicalUserId: String,
    val ownerKey: String,
    val databaseKey: ByteArray,
)
