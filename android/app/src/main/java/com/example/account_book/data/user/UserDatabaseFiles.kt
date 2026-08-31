package com.example.account_book.data.user

import com.example.account_book.auth.requireCanonicalUserId
import com.example.account_book.security.SecurityStorageError
import com.example.account_book.security.SecurityStorageException
import java.io.File
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

internal data class UserDatabaseLocation(
    val canonicalUserId: String,
    val ownerKey: String,
    val databaseFile: File,
    val wrappedKeyDirectory: File,
) {
    val wrappedKeyFile: File = File(wrappedKeyDirectory, WRAPPED_KEY_FILE_NAME)

    companion object {
        const val WRAPPED_KEY_FILE_NAME = "database_key_material.enc"
    }
}

internal class UserDatabaseDeletionTargets internal constructor(
    val location: UserDatabaseLocation,
    val databaseFiles: List<File>,
) {
    override fun toString(): String = "UserDatabaseDeletionTargets(redacted)"
}

internal class UserDatabaseFiles(
    databaseDirectory: File,
    wrappedKeyDirectory: File,
    installationIdentity: String,
    private val databasePrefix: String = PRODUCTION_DATABASE_PREFIX,
) {
    private val databaseRoot = databaseDirectory.canonicalFile
    private val wrappedKeyRoot = wrappedKeyDirectory.canonicalFile
    private val derivationKey = canonicalUuid(installationIdentity).toByteArray(Charsets.US_ASCII)

    init {
        if (databaseRoot == wrappedKeyRoot || databaseRoot.isInside(wrappedKeyRoot) || wrappedKeyRoot.isInside(databaseRoot)) {
            invalid()
        }
        if (databasePrefix != PRODUCTION_DATABASE_PREFIX && !TEST_DATABASE_PREFIX.matches(databasePrefix)) invalid()
    }

    fun resolve(userId: String): UserDatabaseLocation {
        val canonicalUserId = try {
            requireCanonicalUserId(userId)
            userId
        } catch (_: Throwable) {
            invalid()
        }
        val ownerKey = deriveOwnerKey(canonicalUserId)
        val databaseFile = File(databaseRoot, "$databasePrefix$ownerKey.db").canonicalFile
        val keyDirectory = File(wrappedKeyRoot, ownerKey).canonicalFile
        if (databaseFile.parentFile != databaseRoot || keyDirectory.parentFile != wrappedKeyRoot) invalid()
        return UserDatabaseLocation(canonicalUserId, ownerKey, databaseFile, keyDirectory)
    }

    fun deletionTargets(userId: String): UserDatabaseDeletionTargets {
        val location = resolve(userId)
        val main = location.databaseFile
        val targets = listOf(
            main,
            File(main.path + "-wal").canonicalFile,
            File(main.path + "-shm").canonicalFile,
            File(main.path + "-journal").canonicalFile,
        )
        if (targets.any { it.parentFile != databaseRoot } || location.wrappedKeyDirectory.parentFile != wrappedKeyRoot) {
            invalid()
        }
        return UserDatabaseDeletionTargets(location, targets)
    }

    internal fun databaseRootForTest(): File = databaseRoot

    internal fun wrappedKeyRootForTest(): File = wrappedKeyRoot

    internal fun databasePrefixForTest(): String = databasePrefix

    private fun deriveOwnerKey(canonicalUserId: String): String {
        val mac = try {
            Mac.getInstance(HMAC_SHA256).apply {
                init(SecretKeySpec(derivationKey, HMAC_SHA256))
            }
        } catch (_: Throwable) {
            throw SecurityStorageException(SecurityStorageError.CRYPTO_FAILURE)
        }
        val input = "$DERIVATION_DOMAIN\u0000$canonicalUserId".toByteArray(Charsets.US_ASCII)
        val digest = try {
            mac.doFinal(input)
        } catch (_: Throwable) {
            throw SecurityStorageException(SecurityStorageError.CRYPTO_FAILURE)
        } finally {
            input.fill(0)
        }
        return try {
            digest.joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }
        } finally {
            digest.fill(0)
        }
    }

    private fun canonicalUuid(value: String): String {
        val parsed = try {
            UUID.fromString(value)
        } catch (_: Throwable) {
            invalid()
        }
        val canonical = parsed.toString()
        if (value != canonical) invalid()
        return canonical
    }

    private fun File.isInside(other: File): Boolean = path.startsWith(other.path + File.separator)

    companion object {
        private const val HMAC_SHA256 = "HmacSHA256"
        private const val DERIVATION_DOMAIN = "account-book/user-database-owner/v1"
        private const val PRODUCTION_DATABASE_PREFIX = "account_book_secure_"
        private val TEST_DATABASE_PREFIX = Regex("account_book_test_[a-z0-9_]{1,80}_")

        private fun invalid(): Nothing = throw SecurityStorageException(SecurityStorageError.INVALID_FORMAT)
    }
}
