package com.example.account_book.data.user

import android.content.Context
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.account_book.data.user.entity.BookEntity
import com.example.account_book.security.AndroidAtomicFileOperations
import com.example.account_book.security.AndroidKeystoreKeyProvider
import com.example.account_book.security.AtomicEncryptedFileStore
import com.example.account_book.security.DatabaseKeyRecordCodec
import com.example.account_book.security.SecurityAliases
import com.example.account_book.security.StoreFile
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileInputStream
import java.io.RandomAccessFile
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom

@RunWith(AndroidJUnit4::class)
class UserDatabaseLifecycleInstrumentedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private val users = linkedSetOf<String>()
    private var runtime: UserDatabaseInstrumentationRuntime? = null
    private lateinit var sentinelBefore: Snapshot

    @Before
    fun proveTask12StartsWithOnlyThePersistentSentinel() {
        assertEquals(CUTOVER_PACKAGE, context.packageName)
        assertNoTask12Resources()
        sentinelBefore = sentinelSnapshot()
        assertExpectedSentinel(sentinelBefore)
        drainShellCommand("logcat -c")
    }

    @After
    fun removeOnlyRegisteredTask12ResourcesAndRecheckSentinel() = runBlocking {
        runtime?.clearInstrumentationResources(users)
        runtime = null
        users.clear()
        assertNoTask12Resources()
        val sentinelAfter = sentinelSnapshot()
        assertEquals(sentinelBefore, sentinelAfter)
        assertExpectedSentinel(sentinelAfter)
    }

    @Test
    fun realManagerPersistsOnePersonalBookAndSwitchesOneEncryptedHandleAtATime() = runBlocking {
        val events = mutableListOf<DatabaseLifecycleEvent>()
        val fixture = createRuntime(events)
        users += setOf(USER_A, USER_B)
        val locationA = fixture.location(USER_A)
        val locationB = fixture.location(USER_B)

        val firstA = fixture.manager.open(USER_A)
        assertSame(firstA, fixture.manager.open(USER_A))
        assertEquals(BookEntity(), firstA.database().books().findAll().single())
        assertEquals(emptyList<Any>(), firstA.database().categories().findAll())
        assertEncrypted(locationA.databaseFile)
        assertEquals(1, fixture.manager.activeHandleCountForTest())

        fixture.manager.close()
        assertFalse(firstA.isActive())
        val reopenedA = fixture.manager.open(USER_A)
        assertEquals(BookEntity(), reopenedA.database().books().findAll().single())
        val staleBooks = reopenedA.database().books()
        events.clear()

        val handleB = fixture.manager.open(USER_B)
        assertFalse(reopenedA.isActive())
        assertTrue(handleB.isActive())
        assertEquals(USER_B, fixture.manager.activeUserIdForTest())
        assertEquals(1, fixture.manager.activeHandleCountForTest())
        assertEquals(BookEntity(), handleB.database().books().findAll().single())
        assertEquals(emptyList<Any>(), handleB.database().categories().findAll())
        assertEncrypted(locationB.databaseFile)
        assertEquals(
            listOf(
                DatabaseLifecycleEvent.HANDLE_REVOKED,
                DatabaseLifecycleEvent.DATABASE_CLOSED,
                DatabaseLifecycleEvent.FACTORY_PASSPHRASE_CLEARED,
                DatabaseLifecycleEvent.REFERENCES_CLEARED,
                DatabaseLifecycleEvent.DATABASE_OPENING,
                DatabaseLifecycleEvent.HANDLE_PUBLISHED,
            ),
            events,
        )
        assertFailure { reopenedA.database() }
        assertNotNull(captureSuspendFailure { staleBooks.findAll() })

        fixture.manager.close()
        val keyA = fixture.keyStore.loadOrCreate(locationA)
        val keyB = fixture.keyStore.loadOrCreate(locationB)
        val keyBHash: ByteArray
        try {
            assertEquals(32, keyA.size)
            assertEquals(32, keyB.size)
            assertFalse(keyA.contentEquals(keyB))
            keyBHash = MessageDigest.getInstance("SHA-256").digest(keyB)
        } finally {
            keyA.fill(0)
            keyB.fill(0)
        }
        assertFalse(locationA.wrappedKeyFile.readBytes().contentEquals(locationB.wrappedKeyFile.readBytes()))
        fixture.keyStore.deleteRecord(locationA)
        assertFalse(locationA.wrappedKeyFile.exists())
        val reopenedKeyB = fixture.keyStore.loadOrCreate(locationB)
        try {
            assertArrayEquals(keyBHash, MessageDigest.getInstance("SHA-256").digest(reopenedKeyB))
        } finally {
            reopenedKeyB.fill(0)
        }
        assertTrue(locationB.wrappedKeyFile.isFile)
        assertNotEquals(locationA.databaseFile, locationB.databaseFile)
        assertNotEquals(locationA.wrappedKeyFile, locationB.wrappedKeyFile)
        assertSafeLogcat(locationA, locationB)

        println("TASK12_LIFECYCLE personal=1 encrypted=true singleActive=true staleClosed=true keysIndependent=true")
    }

    @Test
    fun missingCorruptMismatchedAndWrongMaterialsFailClosedWithoutChangingInputs() = runBlocking {
        val fixture = createRuntime()
        users += setOf(USER_C, USER_D, USER_E, USER_F, USER_G, USER_H, USER_I)
        val random = SecureRandom()

        val locationC = createAndClose(fixture, USER_C)
        val cDatabaseHash = sha256(locationC.databaseFile)
        val cWrapperHash = sha256(locationC.wrappedKeyFile)
        val wrongAlias = fixture.spec.withTestAlias(SecurityAliases.TEST_ALIAS_PREFIX + "task12_wrong_alias")
        assertNotNull(captureSuspendFailure { fixture.newManagerForTest(wrongAlias).open(USER_C) })
        assertArrayEquals(cDatabaseHash, sha256(locationC.databaseFile))
        assertArrayEquals(cWrapperHash, sha256(locationC.wrappedKeyFile))
        val wrongAad = fixture.spec.withTestAad("account-book/test/task12/wrong-aad".toByteArray())
        assertNotNull(captureSuspendFailure { fixture.newManagerForTest(wrongAad).open(USER_C) })
        assertArrayEquals(cDatabaseHash, sha256(locationC.databaseFile))
        assertArrayEquals(cWrapperHash, sha256(locationC.wrappedKeyFile))

        val locationD = createAndClose(fixture, USER_D)
        val dDatabaseHash = sha256(locationD.databaseFile)
        assertTrue(locationD.wrappedKeyFile.delete())
        assertNotNull(captureSuspendFailure { fixture.manager.open(USER_D) })
        assertArrayEquals(dDatabaseHash, sha256(locationD.databaseFile))
        assertFalse(locationD.wrappedKeyFile.exists())

        val locationE = createAndClose(fixture, USER_E)
        val corruptWrapper = locationE.wrappedKeyFile.readBytes().also { bytes ->
            bytes[bytes.lastIndex] = (bytes.last().toInt() xor 1).toByte()
        }
        locationE.wrappedKeyFile.writeBytes(corruptWrapper)
        val eDatabaseHash = sha256(locationE.databaseFile)
        val eWrapperHash = sha256(locationE.wrappedKeyFile)
        assertNotNull(captureSuspendFailure { fixture.manager.open(USER_E) })
        assertArrayEquals(eDatabaseHash, sha256(locationE.databaseFile))
        assertArrayEquals(eWrapperHash, sha256(locationE.wrappedKeyFile))

        val locationF = createAndClose(fixture, USER_F)
        val wrongDatabaseKey = ByteArray(32).also(random::nextBytes)
        val wrongRecord = DatabaseKeyRecordCodec.encode(locationF, wrongDatabaseKey)
        wrongDatabaseKey.fill(0)
        val wrongEnvelope = try {
            fixture.crypto.encrypt(fixture.spec, wrongRecord)
        } finally {
            wrongRecord.fill(0)
        }
        AtomicEncryptedFileStore(locationF.wrappedKeyDirectory, AndroidAtomicFileOperations)
            .write(StoreFile.DATABASE_KEY_MATERIAL, wrongEnvelope)
        val fDatabaseHash = sha256(locationF.databaseFile)
        val fWrapperHash = sha256(locationF.wrappedKeyFile)
        assertNotNull(captureSuspendFailure { fixture.manager.open(USER_F) })
        assertArrayEquals(fDatabaseHash, sha256(locationF.databaseFile))
        assertArrayEquals(fWrapperHash, sha256(locationF.wrappedKeyFile))

        val locationG = createAndClose(fixture, USER_G)
        RandomAccessFile(locationG.databaseFile, "rw").use { database ->
            assertTrue(database.length() > 192L)
            database.seek(96L)
            database.write(ByteArray(64).also(random::nextBytes))
        }
        val gDatabaseHash = sha256(locationG.databaseFile)
        val gWrapperHash = sha256(locationG.wrappedKeyFile)
        assertNotNull(captureSuspendFailure { fixture.manager.open(USER_G) })
        assertArrayEquals(gDatabaseHash, sha256(locationG.databaseFile))
        assertArrayEquals(gWrapperHash, sha256(locationG.wrappedKeyFile))

        val locationH = createAndClose(fixture, USER_H)
        val ownerMismatchKey = ByteArray(32).also(random::nextBytes)
        val ownerMismatchRecord = DatabaseKeyRecordCodec.encode(locationC, ownerMismatchKey)
        ownerMismatchKey.fill(0)
        val ownerMismatchEnvelope = try {
            fixture.crypto.encrypt(fixture.spec, ownerMismatchRecord)
        } finally {
            ownerMismatchRecord.fill(0)
        }
        AtomicEncryptedFileStore(locationH.wrappedKeyDirectory, AndroidAtomicFileOperations)
            .write(StoreFile.DATABASE_KEY_MATERIAL, ownerMismatchEnvelope)
        val hDatabaseHash = sha256(locationH.databaseFile)
        val hWrapperHash = sha256(locationH.wrappedKeyFile)
        assertNotNull(captureSuspendFailure { fixture.manager.open(USER_H) })
        assertArrayEquals(hDatabaseHash, sha256(locationH.databaseFile))
        assertArrayEquals(hWrapperHash, sha256(locationH.wrappedKeyFile))

        val locationI = createAndClose(fixture, USER_I)
        val purposeKey = ByteArray(32).also(random::nextBytes)
        val purposeMismatchRecord = DatabaseKeyRecordCodec.encode(locationI, purposeKey).also { it[5] = 1 }
        purposeKey.fill(0)
        val purposeMismatchEnvelope = try {
            fixture.crypto.encrypt(fixture.spec, purposeMismatchRecord)
        } finally {
            purposeMismatchRecord.fill(0)
        }
        AtomicEncryptedFileStore(locationI.wrappedKeyDirectory, AndroidAtomicFileOperations)
            .write(StoreFile.DATABASE_KEY_MATERIAL, purposeMismatchEnvelope)
        val iDatabaseHash = sha256(locationI.databaseFile)
        val iWrapperHash = sha256(locationI.wrappedKeyFile)
        assertNotNull(captureSuspendFailure { fixture.manager.open(USER_I) })
        assertArrayEquals(iDatabaseHash, sha256(locationI.databaseFile))
        assertArrayEquals(iWrapperHash, sha256(locationI.wrappedKeyFile))

        val beforeInvalid = task12DatabaseResources()
        assertNotNull(captureSuspendFailure { fixture.manager.open(USER_C.uppercase()) })
        assertEquals(beforeInvalid, task12DatabaseResources())
        assertFailure {
            UserDatabaseManager.createForInstrumentation(
                context = instrumentation.context,
                installationIdentity = INSTALLATION_ID,
            )
        }
        assertSafeLogcat(locationC, locationD, locationE, locationF, locationG, locationH, locationI)

        println(
            "TASK12_FAILURES wrongAlias=true wrongAad=true missingWrapper=true corruptWrapper=true " +
                "wrongKey=true corruptDatabase=true ownerMismatch=true purposeMismatch=true shaPreserved=true",
        )
    }

    private fun createRuntime(
        events: MutableList<DatabaseLifecycleEvent> = mutableListOf(),
    ): UserDatabaseInstrumentationRuntime = UserDatabaseManager.createForInstrumentation(
        context = context,
        installationIdentity = INSTALLATION_ID,
        lifecycleObserver = UserDatabaseLifecycleObserver(events::add),
    ).also { runtime = it }

    private suspend fun createAndClose(
        fixture: UserDatabaseInstrumentationRuntime,
        userId: String,
    ): UserDatabaseLocation {
        val handle = fixture.manager.open(userId)
        assertEquals(BookEntity(), handle.database().books().findAll().single())
        fixture.manager.close()
        return fixture.location(userId).also { location ->
            assertTrue(location.databaseFile.isFile)
            assertTrue(location.wrappedKeyFile.isFile)
        }
    }

    private fun assertEncrypted(database: File) {
        val header = FileInputStream(database).use { input ->
            ByteArray(SQLITE_HEADER.size).also { assertEquals(it.size, input.read(it)) }
        }
        assertFalse(header.contentEquals(SQLITE_HEADER))
    }

    private fun assertSafeLogcat(vararg locations: UserDatabaseLocation) {
        val logcat = drainShellCommand("logcat -d -v brief")
        val forbidden = buildList {
            addAll(listOf(INSTALLATION_ID, USER_A, USER_B, USER_C, USER_D, USER_E, USER_F, USER_G, USER_H, USER_I))
            locations.forEach { location ->
                add(location.databaseFile.absolutePath)
                add(location.wrappedKeyFile.absolutePath)
                add(location.ownerKey)
            }
            add(runtime?.spec?.alias.orEmpty())
            add("SupportFactory")
            add("SQLiteException")
        }.filter(String::isNotEmpty)
        forbidden.forEach { value -> assertFalse("Task 12 logcat leaked a controlled value", logcat.contains(value)) }
    }

    private fun assertNoTask12Resources() {
        assertEquals(emptyList<String>(), task12DatabaseResources())
        assertFalse(File(context.noBackupFilesDir, UserDatabaseInstrumentationRuntime.TEST_WRAPPED_KEY_DIRECTORY).exists())
        assertEquals(emptyList<String>(), task12Aliases())
    }

    private fun task12DatabaseResources(): List<String> =
        context.getDatabasePath("probe").parentFile?.listFiles().orEmpty()
            .filter { it.name.startsWith(UserDatabaseInstrumentationRuntime.TEST_DATABASE_PREFIX) }
            .map(File::getName)
            .sorted()

    private fun task12Aliases(): List<String> {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return keyStore.aliases().toList()
            .filter { it.startsWith(SecurityAliases.TEST_ALIAS_PREFIX + "task12_") }
            .sorted()
    }

    private fun sentinelSnapshot(): Snapshot {
        val sentinel = context.getDatabasePath(LEGACY_DATABASE_NAME)
        assertTrue(sentinel.isFile)
        return Snapshot(sha256(sentinel), sentinel.length(), sentinel.lastModified(), sidecarCount(sentinel))
    }

    private fun assertExpectedSentinel(snapshot: Snapshot) {
        assertEquals(EXPECTED_SENTINEL_SHA256, snapshot.sha256.joinToString("") { "%02x".format(it.toInt() and 0xff) })
        assertEquals(40L, snapshot.length)
        assertEquals(EXPECTED_SENTINEL_MTIME, snapshot.lastModified)
        assertEquals(0, snapshot.sidecars)
    }

    private fun sidecarCount(file: File): Int =
        listOf("-wal", "-shm", "-journal").count { File(file.path + it).exists() }

    private suspend fun captureSuspendFailure(block: suspend () -> Unit): Throwable? = try {
        block()
        null
    } catch (failure: Throwable) {
        failure
    }

    private fun assertFailure(block: () -> Unit) {
        try {
            block()
            fail("Expected revoked database access to fail")
        } catch (_: IllegalStateException) {
            // Expected fixed revoked-handle failure.
        }
    }

    private fun sha256(file: File): ByteArray = MessageDigest.getInstance("SHA-256").digest(file.readBytes())

    private fun drainShellCommand(command: String): String {
        val descriptor: ParcelFileDescriptor = instrumentation.uiAutomation.executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(descriptor).bufferedReader().use { it.readText() }
    }

    private data class Snapshot(
        val sha256: ByteArray,
        val length: Long,
        val lastModified: Long,
        val sidecars: Int,
    ) {
        override fun equals(other: Any?): Boolean = other is Snapshot &&
            sha256.contentEquals(other.sha256) && length == other.length &&
            lastModified == other.lastModified && sidecars == other.sidecars

        override fun hashCode(): Int = sha256.contentHashCode()
    }

    companion object {
        private const val CUTOVER_PACKAGE = "com.example.account_book.cutover"
        private const val INSTALLATION_ID = "abcdefab-cdef-4abc-8def-abcdefabc120"
        private const val USER_A = "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaa121"
        private const val USER_B = "bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbb122"
        private const val USER_C = "cccccccc-cccc-4ccc-8ccc-ccccccccc123"
        private const val USER_D = "dddddddd-dddd-4ddd-8ddd-ddddddddd124"
        private const val USER_E = "eeeeeeee-eeee-4eee-8eee-eeeeeeeee125"
        private const val USER_F = "ffffffff-ffff-4fff-8fff-fffffffff126"
        private const val USER_G = "abcdefab-cdef-4abc-8def-abcdefabc127"
        private const val USER_H = "abcdefab-cdef-4abc-8def-abcdefabc128"
        private const val USER_I = "abcdefab-cdef-4abc-8def-abcdefabc129"
        private const val LEGACY_DATABASE_NAME = "account_book_db"
        private const val EXPECTED_SENTINEL_SHA256 = "be1f63903d54638db8b4d9efeda58bdd7fc98bc705e528697ba0a76376dc2355"
        private const val EXPECTED_SENTINEL_MTIME = 1785651825805L
        private val SQLITE_HEADER = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)
    }
}
