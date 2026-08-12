package com.example.account_book.security

internal enum class EncryptionPurpose(val wireId: Int) {
    REFRESH_CREDENTIAL(1),
    DATABASE_KEY(2),
    INSTALL_IDENTITY(3),
    PENDING_EMAIL(4),
}

internal class SecurityMaterialSpec internal constructor(
    val alias: String,
    val purpose: EncryptionPurpose,
    val cipherType: Int,
    aad: ByteArray,
) {
    private val aadBytes = aad.copyOf()

    init {
        require(alias.isNotBlank())
        require(cipherType in 1..255)
        require(aadBytes.isNotEmpty() && aadBytes.size <= 128)
    }

    fun aadCopy(): ByteArray = aadBytes.copyOf()

    fun withTestAlias(testAlias: String): SecurityMaterialSpec {
        require(alias.startsWith(SecurityAliases.TEST_ALIAS_PREFIX))
        require(testAlias.startsWith(SecurityAliases.TEST_ALIAS_PREFIX))
        return SecurityMaterialSpec(testAlias, purpose, cipherType, aadBytes)
    }

    fun withTestAad(testAad: ByteArray): SecurityMaterialSpec {
        require(alias.startsWith(SecurityAliases.TEST_ALIAS_PREFIX))
        return SecurityMaterialSpec(alias, purpose, cipherType, testAad)
    }
}

internal object SecurityAliases {
    const val TEST_ALIAS_PREFIX = "account_book_test_"

    val REFRESH_CREDENTIAL = SecurityMaterialSpec(
        alias = "account_book_refresh_credential_v1",
        purpose = EncryptionPurpose.REFRESH_CREDENTIAL,
        cipherType = 0x11,
        aad = "account-book/refresh-credential/v1".toByteArray(Charsets.US_ASCII),
    )

    val DATABASE_KEY = SecurityMaterialSpec(
        alias = "account_book_database_key_v1",
        purpose = EncryptionPurpose.DATABASE_KEY,
        cipherType = 0x21,
        aad = "account-book/database-key/v1".toByteArray(Charsets.US_ASCII),
    )

    val INSTALL_IDENTITY = SecurityMaterialSpec(
        alias = "account_book_install_identity_v1",
        purpose = EncryptionPurpose.INSTALL_IDENTITY,
        cipherType = 0x31,
        aad = "account-book/install-identity/v1".toByteArray(Charsets.US_ASCII),
    )

    val PENDING_EMAIL = SecurityMaterialSpec(
        alias = "account_book_pending_email_v1",
        purpose = EncryptionPurpose.PENDING_EMAIL,
        cipherType = 0x41,
        aad = "account-book/pending-email/v1".toByteArray(Charsets.US_ASCII),
    )

    fun testSpec(purpose: EncryptionPurpose, suffix: String): SecurityMaterialSpec {
        require(suffix.matches(Regex("[a-z0-9_]{1,80}")))
        val production = when (purpose) {
            EncryptionPurpose.REFRESH_CREDENTIAL -> REFRESH_CREDENTIAL
            EncryptionPurpose.DATABASE_KEY -> DATABASE_KEY
            EncryptionPurpose.INSTALL_IDENTITY -> INSTALL_IDENTITY
            EncryptionPurpose.PENDING_EMAIL -> PENDING_EMAIL
        }
        return SecurityMaterialSpec(
            alias = TEST_ALIAS_PREFIX + suffix,
            purpose = production.purpose,
            cipherType = production.cipherType,
            aad = "account-book/test/${purpose.name.lowercase()}/v1".toByteArray(Charsets.US_ASCII),
        )
    }

    fun requireDatabaseKeyPurpose(spec: SecurityMaterialSpec) {
        if (spec.purpose != EncryptionPurpose.DATABASE_KEY) {
            throw SecurityStorageException(SecurityStorageError.PURPOSE_MISMATCH)
        }
    }
}
