package com.example.account_book.security

import android.content.Context
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.KeyStore

@RunWith(AndroidJUnit4::class)
class KeystoreStorageInstrumentedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private val testRoot: File by lazy { File(context.noBackupFilesDir, TEST_DIRECTORY) }
    private val aliases = listOf(
        SecurityAliases.testSpec(EncryptionPurpose.REFRESH_CREDENTIAL, "instrumented_refresh"),
        SecurityAliases.testSpec(EncryptionPurpose.DATABASE_KEY, "instrumented_database"),
        SecurityAliases.testSpec(EncryptionPurpose.INSTALL_IDENTITY, "instrumented_identity"),
        SecurityAliases.testSpec(EncryptionPurpose.PENDING_EMAIL, "instrumented_pending_email"),
    )

    @Before
    fun provePreviousRunLeftNoTask09Resources() {
        assertTrue(testRoot.canonicalPath.startsWith(context.noBackupFilesDir.canonicalPath + File.separator))
        assertFalse("A prior Task 09 ciphertext or temp file remains", testRoot.exists())
        assertEquals(emptyList<String>(), testAliasesInKeystore())
        drainShellCommand("logcat -c")
    }

    @After
    fun removeOnlyTask09TestResources() {
        val keyProvider = AndroidKeystoreKeyProvider()
        aliases.forEach { keyProvider.delete(it.alias) }
        testAliasesInKeystore().forEach { alias ->
            if (!alias.startsWith(TEST_ALIAS_PREFIX)) fail("Unexpected Keystore cleanup scope")
            keyProvider.delete(alias)
        }
        if (testRoot.exists() && !testRoot.deleteRecursively()) {
            fail("Unable to delete Task 09 test storage")
        }
        assertEquals(emptyList<String>(), testAliasesInKeystore())
        assertFalse(testRoot.exists())
    }

    @Test
    fun realKeystoreAtomicCredentialsAndDeviceIdentityFailSafelyAndLeaveNoSecretsInLogcat() {
        val refreshSpec = aliases[0]
        val databaseSpec = aliases[1]
        val identitySpec = aliases[2]
        val pendingEmailSpec = aliases[3]
        val crypto = KeystoreAesGcm(AndroidKeystoreKeyProvider())
        val files = AtomicEncryptedFileStore(testRoot, AndroidAtomicFileOperations)
        val credentials = CredentialStore(files, crypto, refreshSpec)
        val identities = DeviceIdentityStore(files, crypto, identitySpec)
        val userId = "00000000-0000-4000-8000-000000000909"
        val refreshMarker = "task09-refresh-secret-marker"
        val keyMarker = "task09-database-key-marker".toByteArray()
        val emailMarker = "task09-pending-email-marker@example.invalid"

        credentials.save(userId, refreshMarker.toByteArray())
        val deviceId = identities.getOrCreate()
        val databaseEnvelope = crypto.encrypt(databaseSpec, keyMarker)
        assertArrayEquals(keyMarker, crypto.decrypt(databaseSpec, databaseEnvelope))
        val pendingEmailEnvelope = crypto.encrypt(pendingEmailSpec, emailMarker.toByteArray())
        assertArrayEquals(emailMarker.toByteArray(), crypto.decrypt(pendingEmailSpec, pendingEmailEnvelope))

        val recreatedCrypto = KeystoreAesGcm(AndroidKeystoreKeyProvider())
        val recreatedFiles = AtomicEncryptedFileStore(testRoot, AndroidAtomicFileOperations)
        assertArrayEquals(
            refreshMarker.toByteArray(),
            CredentialStore(recreatedFiles, recreatedCrypto, refreshSpec).read(userId)!!.refreshTokenCopy(),
        )
        assertEquals(deviceId, DeviceIdentityStore(recreatedFiles, recreatedCrypto, identitySpec).getOrCreate())

        assertInstrumentedError(SecurityStorageError.PURPOSE_MISMATCH) {
            recreatedCrypto.decrypt(databaseSpec, recreatedFiles.read(StoreFile.REFRESH_CREDENTIAL)!!)
        }
        val wrongAlias = refreshSpec.withTestAlias("account_book_test_instrumented_wrong")
        assertInstrumentedError(SecurityStorageError.KEY_UNAVAILABLE) {
            recreatedCrypto.decrypt(wrongAlias, recreatedFiles.read(StoreFile.REFRESH_CREDENTIAL)!!)
        }
        assertFalse(AndroidKeystoreKeyProvider().contains(wrongAlias.alias))
        val wrongAad = refreshSpec.withTestAad("account-book/test/instrumented/wrong".toByteArray())
        assertInstrumentedError(SecurityStorageError.CRYPTO_FAILURE) {
            recreatedCrypto.decrypt(wrongAad, recreatedFiles.read(StoreFile.REFRESH_CREDENTIAL)!!)
        }

        val originalCiphertext = recreatedFiles.read(StoreFile.REFRESH_CREDENTIAL)!!.copyOf()
        val tampered = originalCiphertext.copyOf().also {
            it[it.lastIndex] = (it.last().toInt() xor 1).toByte()
        }
        recreatedFiles.write(StoreFile.REFRESH_CREDENTIAL, tampered)
        assertInstrumentedError(SecurityStorageError.CRYPTO_FAILURE) { credentials.read(userId) }
        assertArrayEquals(tampered, recreatedFiles.read(StoreFile.REFRESH_CREDENTIAL))
        recreatedFiles.write(StoreFile.REFRESH_CREDENTIAL, originalCiphertext)

        recreatedCrypto.deleteKey(refreshSpec)
        assertInstrumentedError(SecurityStorageError.KEY_UNAVAILABLE) { credentials.read(userId) }
        assertArrayEquals(originalCiphertext, recreatedFiles.read(StoreFile.REFRESH_CREDENTIAL))
        assertFalse(AndroidKeystoreKeyProvider().contains(refreshSpec.alias))
        assertEquals(
            listOf(StoreFile.REFRESH_CREDENTIAL.fileName, StoreFile.DEVICE_IDENTITY.fileName).sorted(),
            testRoot.listFiles().orEmpty().map { it.name }.sorted(),
        )
        assertTrue(testRoot.listFiles().orEmpty().none { it.name.contains(".tmp.") })

        val logcat = drainShellCommand("logcat -d -v brief")
        listOf(
            refreshMarker,
            keyMarker.toString(Charsets.UTF_8),
            emailMarker,
            deviceId,
            testRoot.absolutePath,
        ).forEach { forbidden ->
            assertFalse("Logcat leaked a Task 09 controlled value", logcat.contains(forbidden))
        }
        assertFalse(originalCiphertext.toString(Charsets.ISO_8859_1).contains(refreshMarker))
        assertFalse(
            recreatedFiles.read(StoreFile.DEVICE_IDENTITY)!!
                .toString(Charsets.ISO_8859_1)
                .contains(deviceId),
        )
        assertNotEquals(refreshMarker, originalCiphertext.toString(Charsets.UTF_8))
    }

    private fun testAliasesInKeystore(): List<String> {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return keyStore.aliases().toList().filter { it.startsWith(TEST_ALIAS_PREFIX) }.sorted()
    }

    private fun assertInstrumentedError(expected: SecurityStorageError, block: () -> Unit) {
        try {
            block()
            fail("Expected security storage failure")
        } catch (failure: SecurityStorageException) {
            assertEquals(expected, failure.error)
            assertEquals(expected.name, failure.message)
        }
    }

    private fun drainShellCommand(command: String): String {
        val descriptor: ParcelFileDescriptor = instrumentation.uiAutomation.executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(descriptor).bufferedReader().use { it.readText() }
    }

    companion object {
        private const val TEST_ALIAS_PREFIX = "account_book_test_"
        private const val TEST_DIRECTORY = "task09_keystore_storage_test"
    }
}
