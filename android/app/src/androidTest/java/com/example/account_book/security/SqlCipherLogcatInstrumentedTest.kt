package com.example.account_book.security

import android.content.Context
import android.os.ParcelFileDescriptor
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.account_book.SmokeDatabase
import com.example.account_book.SmokeRecord
import com.example.account_book.SqlCipherLoggingPolicy
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.RandomAccessFile
import java.security.KeyStore
import java.security.MessageDigest
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class SqlCipherLogcatInstrumentedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private val testRoot: File by lazy { File(context.noBackupFilesDir, TEST_DIRECTORY) }
    private val databaseSpec = SecurityAliases.testSpec(EncryptionPurpose.DATABASE_KEY, TEST_ALIAS_SUFFIX)
    private val databaseNames = mutableListOf<String>()

    @Before
    fun provePreviousRunLeftNoTask10Resources() {
        assertTrue(testRoot.canonicalPath.startsWith(context.noBackupFilesDir.canonicalPath + File.separator))
        assertFalse("A prior Task 10 encrypted material or temp file remains", testRoot.exists())
        assertEquals(emptyList<String>(), testAliasesInKeystore())
        drainShellCommand("logcat -c")
    }

    @After
    fun removeOnlyTask10Resources() {
        databaseNames.forEach(::deleteTaskDatabase)
        databaseNames.clear()
        AndroidKeystoreKeyProvider().delete(databaseSpec.alias)
        if (testRoot.exists() && !testRoot.deleteRecursively()) {
            fail("Unable to delete Task 10 test storage")
        }
        assertEquals(emptyList<String>(), testAliasesInKeystore())
        assertFalse(testRoot.exists())
    }

    @Test
    fun sqlCipherFailuresEmitOnlyFixedCategoriesAndDiagnosticIds() {
        SqlCipherLoggingPolicy.requireInstalled()
        System.loadLibrary("sqlcipher")

        val userFileMarker = "user_${UUID.randomUUID().toString().replace("-", "")}"
        val primaryName = newDatabaseName("primary_$userFileMarker")
        val corruptName = newDatabaseName("corrupt")
        val primaryFile = context.getDatabasePath(primaryName)
        val corruptFile = context.getDatabasePath(corruptName)
        val passphraseMarker = "task10-passphrase-${UUID.randomUUID()}"
        val wrongKeyMarker = "task10-wrong-key-${UUID.randomUUID()}"
        val businessMarker = "task10-business-${UUID.randomUUID()}"
        val passphrase = passphraseMarker.toByteArray(Charsets.UTF_8)
        val wrongPassphrase = wrongKeyMarker.toByteArray(Charsets.UTF_8)
        val crypto = KeystoreAesGcm(AndroidKeystoreKeyProvider())
        val files = AtomicEncryptedFileStore(testRoot, AndroidAtomicFileOperations)

        try {
            files.write(StoreFile.DATABASE_KEY_MATERIAL, crypto.encrypt(databaseSpec, passphrase))
            withDatabase(primaryName, unwrapDatabaseKey(files, crypto)) { database ->
                val id = database.records().insert(SmokeRecord(value = businessMarker))
                assertEquals(businessMarker, database.records().findById(id)?.value)
            }

            val primaryHash = sha256(primaryFile)
            val wrongKeyFailure = captureOpenFailure {
                withDatabase(primaryName, wrongPassphrase.copyOf()) { database ->
                    database.openHelper.writableDatabase
                }
            }
            assertNotNull(wrongKeyFailure)
            val wrongKeyDiagnostic = SafeDiagnosticLogger.record(DiagnosticCategory.SQLCIPHER_WRONG_KEY)
            assertArrayEquals(primaryHash, sha256(primaryFile))

            primaryFile.copyTo(corruptFile, overwrite = true)
            RandomAccessFile(corruptFile, "rw").use { file ->
                file.seek(64)
                file.write(ByteArray(64) { 0x5a })
            }
            val corruptHash = sha256(corruptFile)
            val corruptFailure = captureOpenFailure {
                withDatabase(corruptName, unwrapDatabaseKey(files, crypto)) { database ->
                    database.openHelper.writableDatabase
                }
            }
            assertNotNull(corruptFailure)
            val corruptDiagnostic = SafeDiagnosticLogger.record(DiagnosticCategory.SQLCIPHER_CORRUPT_CIPHERTEXT)
            assertArrayEquals(corruptHash, sha256(corruptFile))

            val openFailure = captureOpenFailure {
                withDatabase(primaryName, ByteArray(32)) { database ->
                    database.openHelper.writableDatabase
                }
            }
            assertNotNull(openFailure)
            val openDiagnostic = SafeDiagnosticLogger.record(DiagnosticCategory.SQLCIPHER_OPEN_FAILED)
            assertArrayEquals(primaryHash, sha256(primaryFile))

            val logcat = drainShellCommand("logcat -d -v threadtime")
            listOf(
                passphraseMarker,
                wrongKeyMarker,
                businessMarker,
                userFileMarker,
                primaryName,
                corruptName,
                primaryFile.absolutePath,
                corruptFile.absolutePath,
                testRoot.absolutePath,
                databaseSpec.alias,
            ).forEach { forbidden ->
                assertFalse("Logcat leaked a Task 10 controlled value", logcat.contains(forbidden))
            }

            val expectedEvents = listOf(
                "SQLCIPHER_WRONG_KEY diagnosticId=$wrongKeyDiagnostic",
                "SQLCIPHER_CORRUPT_CIPHERTEXT diagnosticId=$corruptDiagnostic",
                "SQLCIPHER_OPEN_FAILED diagnosticId=$openDiagnostic",
            )
            val diagnosticLines = logcat.lines().filter { it.contains(LOG_TAG) }
            assertEquals(3, diagnosticLines.size)
            expectedEvents.forEach { event ->
                assertEquals(1, diagnosticLines.count { line -> line.endsWith(event) })
            }
            diagnosticLines.forEach { line ->
                val event = line.substringAfter("$LOG_TAG: ")
                assertTrue(DIAGNOSTIC_EVENT.matches(event))
            }

            assertTrue(files.exists(StoreFile.DATABASE_KEY_MATERIAL))
            assertTrue(testRoot.listFiles().orEmpty().none { it.name.contains(".tmp.") })
        } finally {
            passphrase.fill(0)
            wrongPassphrase.fill(0)
        }
    }

    private fun unwrapDatabaseKey(
        files: AtomicEncryptedFileStore,
        crypto: KeystoreAesGcm,
    ): ByteArray = crypto.decrypt(databaseSpec, requireNotNull(files.read(StoreFile.DATABASE_KEY_MATERIAL)))

    private fun withDatabase(name: String, factoryPassphrase: ByteArray, block: (SmokeDatabase) -> Unit) {
        val database = Room.databaseBuilder(context, SmokeDatabase::class.java, name)
            .openHelperFactory(SupportOpenHelperFactory(factoryPassphrase))
            .build()
        try {
            block(database)
        } finally {
            database.close()
            factoryPassphrase.fill(0)
        }
    }

    private fun newDatabaseName(role: String): String =
        "account_book_test_task10_${role}_${UUID.randomUUID().toString().replace("-", "")}.db".also { name ->
            check(name != "account_book_db")
            databaseNames += name
            deleteTaskDatabase(name)
        }

    private fun deleteTaskDatabase(name: String) {
        check(name.startsWith("account_book_test_task10_") && name.endsWith(".db"))
        context.deleteDatabase(name)
        val databaseFile = context.getDatabasePath(name)
        listOf(
            databaseFile,
            File(databaseFile.path + "-wal"),
            File(databaseFile.path + "-shm"),
            File(databaseFile.path + "-journal"),
        ).forEach { file ->
            if (file.exists() && !file.delete()) fail("Unable to delete Task 10 database resource")
        }
    }

    private fun testAliasesInKeystore(): List<String> {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return keyStore.aliases().toList().filter { it.startsWith(SecurityAliases.TEST_ALIAS_PREFIX) }.sorted()
    }

    private fun captureOpenFailure(block: () -> Unit): Throwable? = try {
        block()
        null
    } catch (failure: Throwable) {
        failure
    }

    private fun sha256(file: File): ByteArray = MessageDigest.getInstance("SHA-256").digest(file.readBytes())

    private fun drainShellCommand(command: String): String {
        val descriptor: ParcelFileDescriptor = instrumentation.uiAutomation.executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(descriptor).bufferedReader().use { it.readText() }
    }

    companion object {
        private const val TEST_DIRECTORY = "account_book_test_task10_sqlcipher"
        private const val TEST_ALIAS_SUFFIX = "task10_sqlcipher"
        private const val LOG_TAG = "AccountBookSecurity"
        private val DIAGNOSTIC_EVENT = Regex(
            "^SQLCIPHER_(?:WRONG_KEY|CORRUPT_CIPHERTEXT|OPEN_FAILED) diagnosticId=" +
                "[0-9a-f]{8}-[0-9a-f]{4}-[1-5][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$",
        )
    }
}
