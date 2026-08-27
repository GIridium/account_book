package com.example.account_book.data.user

import com.example.account_book.security.DatabaseKeyProvider
import com.example.account_book.security.DatabaseKeyDeletion
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger

class UserDatabaseManagerTest {
    @Test
    fun sameUserReusesOneHandleAndCloseZerosTheFactoryPassphrase() = runTest {
        val fixture = fixture()

        val first = fixture.manager.open(USER_A)
        val second = fixture.manager.open(USER_A)

        assertSame(first, second)
        assertEquals(1, fixture.opener.openCount)
        assertEquals(1, fixture.manager.activeHandleCountForTest())
        assertTrue(fixture.keys.issuedKeys.single().all { it == 0.toByte() })
        assertTrue(fixture.opener.sessions.single().factoryPassphrase.any { it != 0.toByte() })
        fixture.manager.close()
        assertFalse(first.isActive())
        assertTrue(fixture.opener.sessions.single().factoryPassphrase.all { it == 0.toByte() })
        assertEquals(0, fixture.manager.activeHandleCountForTest())
    }

    @Test
    fun switchRevokesClosesZerosAndClearsACompletelyBeforeOpeningB() = runTest {
        val fixture = fixture()
        val first = fixture.manager.open(USER_A)
        fixture.events.clear()

        val second = fixture.manager.open(USER_B)

        assertNotSame(first, second)
        assertFalse(first.isActive())
        assertTrue(second.isActive())
        assertEquals(USER_B, fixture.manager.activeUserIdForTest())
        assertEquals(1, fixture.manager.activeHandleCountForTest())
        assertEquals(1, fixture.opener.maximumActiveSessions)
        assertEquals(
            listOf(
                DatabaseLifecycleEvent.HANDLE_REVOKED,
                DatabaseLifecycleEvent.DATABASE_CLOSED,
                DatabaseLifecycleEvent.FACTORY_PASSPHRASE_CLEARED,
                DatabaseLifecycleEvent.REFERENCES_CLEARED,
                DatabaseLifecycleEvent.DATABASE_OPENING,
                DatabaseLifecycleEvent.HANDLE_PUBLISHED,
            ),
            fixture.events,
        )
        assertTrue(fixture.opener.sessions.first().factoryPassphrase.all { it == 0.toByte() })
    }

    @Test
    fun failedSwitchLeavesNoActiveUserAndNeverReactivatesA() = runTest {
        val fixture = fixture(failingUserId = USER_B)
        val first = fixture.manager.open(USER_A)

        try {
            fixture.manager.open(USER_B)
            fail("Expected the B database open to fail")
        } catch (_: IllegalStateException) {
            // Expected fixed fake open failure.
        }

        assertFalse(first.isActive())
        assertEquals(null, fixture.manager.activeUserIdForTest())
        assertEquals(0, fixture.manager.activeHandleCountForTest())
        assertEquals(0, fixture.opener.activeSessions)
        assertTrue(fixture.opener.lastAttemptedPassphrase!!.all { it == 0.toByte() })
    }

    @Test
    fun concurrentOpenAndSwitchNeverPublishTwoHandles() = runTest {
        val fixture = fixture(yieldDuringOpen = true)
        val handles = (0 until 40).map { index ->
            async { fixture.manager.open(if (index % 2 == 0) USER_A else USER_B) }
        }.awaitAll()

        assertEquals(1, fixture.manager.activeHandleCountForTest())
        assertEquals(1, fixture.opener.maximumActiveSessions)
        assertEquals(1, handles.count(UserDatabaseHandle::isActive))
        assertTrue(handles.filterNot(UserDatabaseHandle::isActive).all { !it.isActive() })
    }

    @Test
    fun destroyIsSerializedAndPermanentlyRejectsNewHandles() = runTest {
        val fixture = fixture()
        val handle = fixture.manager.open(USER_A)

        fixture.manager.destroy()

        assertFalse(handle.isActive())
        assertTrue(fixture.opener.sessions.single().factoryPassphrase.all { it == 0.toByte() })
        try {
            fixture.manager.open(USER_A)
            fail("Expected destroyed manager to reject an open")
        } catch (_: IllegalStateException) {
            // Expected fixed destroyed-state failure.
        }
    }

    @Test
    fun exactClosedUserDeletionRemovesOnlyCurrentDatabaseSidecarsAndWrappedRecord() = runTest {
        val fixture = fixture()
        val current = fixture.files.resolve(USER_A)
        val other = fixture.files.resolve(USER_B)
        val legacy = File(fixture.files.databaseRootForTest(), "account_book_db")
        listOf(
            current.databaseFile,
            File(current.databaseFile.path + "-wal"),
            File(current.databaseFile.path + "-shm"),
            File(current.databaseFile.path + "-journal"),
        ).forEach { it.parentFile.mkdirs(); it.writeText("current") }
        current.wrappedKeyDirectory.mkdirs()
        current.wrappedKeyFile.writeText("wrapped")
        other.databaseFile.parentFile.mkdirs()
        other.databaseFile.writeText("other")
        other.wrappedKeyDirectory.mkdirs()
        other.wrappedKeyFile.writeText("other-key")
        legacy.writeText("legacy")

        fixture.manager.deleteClosedUserData(USER_A)

        assertTrue(
            listOf(
                current.databaseFile,
                File(current.databaseFile.path + "-wal"),
                File(current.databaseFile.path + "-shm"),
                File(current.databaseFile.path + "-journal"),
            ).none(File::exists),
        )
        assertFalse(current.wrappedKeyFile.exists())
        assertTrue(other.databaseFile.exists())
        assertTrue(other.wrappedKeyFile.exists())
        assertTrue(legacy.exists())
        assertEquals(listOf(current.ownerKey), fixture.keys.deletedOwnerKeys)
    }

    @Test
    fun unknownWrappedKeyFileFailsClosedBeforeDatabaseDeletion() = runTest {
        val fixture = fixture()
        val current = fixture.files.resolve(USER_A)
        current.databaseFile.parentFile.mkdirs()
        current.databaseFile.writeText("retained")
        current.wrappedKeyDirectory.mkdirs()
        File(current.wrappedKeyDirectory, "unexpected.bin").writeText("unknown")

        val failure = runCatching { fixture.manager.deleteClosedUserData(USER_A) }.exceptionOrNull()

        assertEquals("USER_DATABASE_DELETE_BOUNDARY", failure?.message)
        assertTrue(current.databaseFile.exists())
        assertTrue(fixture.keys.deletedOwnerKeys.isEmpty())
    }

    @Test
    fun productionTreeHasNoLegacyBuilderMigrationOrFallback() {
        val root = File("src/main/java")
        val sources = root.walkTopDown().filter { it.isFile && it.extension == "kt" }.toList()
        val combined = sources.joinToString("\n") { it.readText() }
        val mainActivity = File(root, "com/example/account_book/MainActivity.kt").readText()
        val managerSource = File(root, "com/example/account_book/data/user/UserDatabaseManager.kt").readText()

        assertFalse(combined.contains("AppDatabase.getDatabase"))
        assertFalse(combined.contains("MIGRATION_1_2"))
        assertFalse(combined.contains("fallbackToDestructiveMigration"))
        assertEquals(
            listOf("com/example/account_book/data/user/LegacyDatabaseDetector.kt"),
            sources.filter { it.readText().contains("account_book_db") }
                .map { it.relativeTo(root).invariantSeparatorsPath }
                .sorted(),
        )
        assertFalse(mainActivity.contains("UserDatabaseManager"))
        val noopIndex = managerSource.indexOf("Logger.setTarget(NoopTarget())")
        val loadIndex = managerSource.indexOf("System.loadLibrary(SQLCIPHER_LIBRARY_NAME)")
        val factoryIndex = managerSource.indexOf("::SupportOpenHelperFactory")
        val roomIndex = managerSource.indexOf("Room.databaseBuilder")
        assertTrue(noopIndex >= 0 && noopIndex < loadIndex)
        assertTrue(loadIndex < factoryIndex && factoryIndex < roomIndex)
    }

    private fun fixture(
        failingUserId: String? = null,
        yieldDuringOpen: Boolean = false,
    ): Fixture {
        val root = Files.createTempDirectory("task12_manager_").toFile()
        val files = UserDatabaseFiles(
            File(root, "databases"),
            File(root, "wrapped"),
            INSTALLATION_ID,
            TEST_PREFIX,
        )
        val keys = FakeKeys()
        val opener = FakeOpener(failingUserId, yieldDuringOpen)
        val events = mutableListOf<DatabaseLifecycleEvent>()
        val manager = UserDatabaseManager(
            files = files,
            keys = keys,
            opener = opener,
            lifecycleObserver = UserDatabaseLifecycleObserver(events::add),
            diagnostic = { },
        )
        return Fixture(manager, keys, opener, events, files)
    }

    private class FakeKeys : DatabaseKeyProvider, DatabaseKeyDeletion {
        private val counter = AtomicInteger()
        val issuedKeys = mutableListOf<ByteArray>()
        val deletedOwnerKeys = mutableListOf<String>()

        override fun loadOrCreate(location: UserDatabaseLocation): ByteArray =
            ByteArray(32) { (counter.incrementAndGet() and 0xff).toByte() }.also(issuedKeys::add)

        override fun deleteRecord(location: UserDatabaseLocation) {
            if (location.wrappedKeyFile.exists() && !location.wrappedKeyFile.delete()) error("CONTROLLED_DELETE_FAILURE")
            deletedOwnerKeys += location.ownerKey
        }
    }

    private class FakeOpener(
        private val failingUserId: String?,
        private val yieldDuringOpen: Boolean,
    ) : ManagedUserDatabaseOpener {
        val sessions = mutableListOf<FakeSession>()
        var openCount = 0
        var activeSessions = 0
        var maximumActiveSessions = 0
        var lastAttemptedPassphrase: ByteArray? = null

        override suspend fun open(
            location: UserDatabaseLocation,
            factoryPassphrase: ByteArray,
        ): ManagedUserDatabaseSession {
            openCount += 1
            lastAttemptedPassphrase = factoryPassphrase
            if (yieldDuringOpen) yield()
            if (location.canonicalUserId == failingUserId) throw IllegalStateException("FAKE_DATABASE_OPEN_FAILED")
            activeSessions += 1
            maximumActiveSessions = maxOf(maximumActiveSessions, activeSessions)
            return FakeSession(factoryPassphrase) { activeSessions -= 1 }.also(sessions::add)
        }
    }

    private class FakeSession(
        val factoryPassphrase: ByteArray,
        private val onClose: () -> Unit,
    ) : ManagedUserDatabaseSession {
        override val database: UserDatabase? = null
        private var closed = false

        override suspend fun initializePersonalBook() = Unit

        override fun closeDatabase() {
            check(!closed)
            closed = true
            onClose()
        }

        override fun clearFactoryPassphrase() {
            factoryPassphrase.fill(0)
        }
    }

    private data class Fixture(
        val manager: UserDatabaseManager,
        val keys: FakeKeys,
        val opener: FakeOpener,
        val events: MutableList<DatabaseLifecycleEvent>,
        val files: UserDatabaseFiles,
    )

    companion object {
        private const val TEST_PREFIX = "account_book_test_task12_"
        private const val INSTALLATION_ID = "00000000-0000-4000-8000-000000001200"
        private const val USER_A = "00000000-0000-4000-8000-000000001211"
        private const val USER_B = "00000000-0000-4000-8000-000000001212"
    }
}
