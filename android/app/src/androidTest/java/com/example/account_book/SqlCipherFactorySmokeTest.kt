package com.example.account_book

import android.content.Context
import android.os.ParcelFileDescriptor
import androidx.compose.material3.Text
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.navigation.testing.TestNavHostController
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import net.zetetic.database.Logger
import net.zetetic.database.NoopTarget
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileInputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class SqlCipherFactorySmokeTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private val databaseNames = mutableListOf<String>()

    @Before
    fun clearLogcatBeforeSqlCipherOperations() {
        disableSqlCipherJavaLogging()
        drainShellCommand("logcat -c")
    }

    @After
    fun deleteOnlyTaskDatabaseResources() {
        databaseNames.forEach(::deleteTaskDatabase)
        databaseNames.clear()
    }

    @Test
    fun approvedComposeNavigationAndRoomTestDependenciesAreAvailable() {
        composeRule.setContent { Text("Task 08 dependency smoke") }
        assertNotNull(TestNavHostController(context))
        assertNotNull(MigrationTestHelper::class.java)
    }

    @Test
    fun encryptedRoomSupportsCreateCloseReopenDaoAndSafeFailuresWithoutLogLeaks() {
        val databaseName = newDatabaseName("primary")
        val corruptDatabaseName = newDatabaseName("corrupt")
        val databaseFile = context.getDatabasePath(databaseName)
        val corruptDatabaseFile = context.getDatabasePath(corruptDatabaseName)
        val passphraseMarker = "task08-passphrase-marker"
        val businessMarker = "task08-business-value"
        val passphrase = passphraseMarker.toByteArray(Charsets.UTF_8)
        val firstFactoryPassphrase = passphrase.copyOf()
        val reopenFactoryPassphrase = passphrase.copyOf()
        val wrongPassphrase = "task08-wrong-passphrase".toByteArray(Charsets.UTF_8)
        val corruptFactoryPassphrase = passphrase.copyOf()

        try {
            disableSqlCipherJavaLogging()
            System.loadLibrary("sqlcipher")

            withDatabase(databaseName, firstFactoryPassphrase) { database ->
                val id = database.records().insert(SmokeRecord(value = businessMarker))
                assertEquals(businessMarker, database.records().findById(id)?.value)
            }

            assertTrue(databaseFile.isFile)
            assertFalse(readHeader(databaseFile).contentEquals(SQLITE_PLAINTEXT_HEADER))

            withDatabase(databaseName, reopenFactoryPassphrase) { database ->
                assertEquals(businessMarker, database.records().findAll().single().value)
            }

            val encryptedHashBeforeWrongKey = sha256(databaseFile)
            val wrongKeyFailure = captureOpenFailure {
                withDatabase(databaseName, wrongPassphrase) { database ->
                    database.openHelper.writableDatabase
                }
            }
            assertNotNull(wrongKeyFailure)
            assertTrue(databaseFile.isFile)
            assertArrayEquals(encryptedHashBeforeWrongKey, sha256(databaseFile))

            databaseFile.copyTo(corruptDatabaseFile, overwrite = true)
            RandomAccessFile(corruptDatabaseFile, "rw").use { it.setLength(128) }
            val corruptHashBeforeOpen = sha256(corruptDatabaseFile)
            val corruptFailure = captureOpenFailure {
                withDatabase(corruptDatabaseName, corruptFactoryPassphrase) { database ->
                    database.openHelper.writableDatabase
                }
            }
            assertNotNull(corruptFailure)
            assertTrue(corruptDatabaseFile.isFile)
            assertArrayEquals(corruptHashBeforeOpen, sha256(corruptDatabaseFile))

            val logcat = drainShellCommand("logcat -d -v brief")
            val forbiddenValues = listOf(
                passphraseMarker,
                businessMarker,
                databaseFile.absolutePath,
                corruptDatabaseFile.absolutePath,
            )
            forbiddenValues.forEach { forbidden ->
                assertFalse("Logcat leaked a Task 08 marker", logcat.contains(forbidden))
            }
        } finally {
            passphrase.fill(0)
            firstFactoryPassphrase.fill(0)
            reopenFactoryPassphrase.fill(0)
            wrongPassphrase.fill(0)
            corruptFactoryPassphrase.fill(0)
        }
    }

    private fun disableSqlCipherJavaLogging() {
        Logger.setTarget(NoopTarget())
    }

    private fun openDatabase(name: String, factoryPassphrase: ByteArray): SmokeDatabase =
        Room.databaseBuilder(context, SmokeDatabase::class.java, name)
            .openHelperFactory(SupportOpenHelperFactory(factoryPassphrase))
            .build()

    private fun <T> withDatabase(
        name: String,
        factoryPassphrase: ByteArray,
        block: (SmokeDatabase) -> T,
    ): T {
        val database = openDatabase(name, factoryPassphrase)
        return try {
            block(database)
        } finally {
            database.close()
        }
    }

    private fun newDatabaseName(role: String): String =
        "task08_${role}_${UUID.randomUUID().toString().replace("-", "")}.db".also {
            check(it != "account_book_db")
            databaseNames += it
            deleteTaskDatabase(it)
        }

    private fun deleteTaskDatabase(name: String) {
        check(name.startsWith("task08_") && name.endsWith(".db"))
        context.deleteDatabase(name)
        val databaseFile = context.getDatabasePath(name)
        listOf(
            databaseFile,
            File(databaseFile.path + "-wal"),
            File(databaseFile.path + "-shm"),
            File(databaseFile.path + "-journal"),
        ).forEach { file ->
            if (file.exists() && !file.delete()) {
                fail("Unable to delete Task 08 database resource")
            }
        }
    }

    private fun captureOpenFailure(block: () -> Unit): Throwable? =
        try {
            block()
            null
        } catch (failure: Throwable) {
            failure
        }

    private fun readHeader(file: File): ByteArray =
        FileInputStream(file).use { input ->
            ByteArray(SQLITE_PLAINTEXT_HEADER.size).also { header ->
                assertEquals(header.size, input.read(header))
            }
        }

    private fun sha256(file: File): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(file.readBytes())

    private fun drainShellCommand(command: String): String {
        val descriptor: ParcelFileDescriptor = instrumentation.uiAutomation.executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(descriptor).bufferedReader().use { it.readText() }
    }

    companion object {
        private val SQLITE_PLAINTEXT_HEADER = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)
    }
}

@Entity(tableName = "task08_smoke_records")
data class SmokeRecord(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val value: String,
)

@Dao
interface SmokeRecordDao {
    @Insert
    fun insert(record: SmokeRecord): Long

    @Query("SELECT * FROM task08_smoke_records WHERE id = :id")
    fun findById(id: Long): SmokeRecord?

    @Query("SELECT * FROM task08_smoke_records ORDER BY id")
    fun findAll(): List<SmokeRecord>
}

@Database(entities = [SmokeRecord::class], version = 1, exportSchema = false)
abstract class SmokeDatabase : RoomDatabase() {
    abstract fun records(): SmokeRecordDao
}
