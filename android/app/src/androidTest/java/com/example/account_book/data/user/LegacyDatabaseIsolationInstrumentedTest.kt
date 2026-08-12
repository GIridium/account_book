package com.example.account_book.data.user

import android.net.TrafficStats
import android.os.ParcelFileDescriptor
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.account_book.MainActivity
import com.example.account_book.security.SecurityAliases
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest

@RunWith(AndroidJUnit4::class)
class LegacyDatabaseIsolationInstrumentedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Before
    fun proveNoTask12ResourcesExist() {
        assertEquals(CUTOVER_PACKAGE, context.packageName)
        assertEquals(emptyList<String>(), task12DatabaseResources())
        assertFalse(File(context.noBackupFilesDir, UserDatabaseInstrumentationRuntime.TEST_WRAPPED_KEY_DIRECTORY).exists())
        assertEquals(emptyList<String>(), task12Aliases())
    }

    @Test
    fun detectorReportsOnlyMainFileExistenceAndLeavesTheSentinelByteExact() {
        val sentinel = context.getDatabasePath(LEGACY_DATABASE_NAME)
        val before = Snapshot.capture(sentinel)
        assertExpectedSentinel(before)

        val detector = LegacyDatabaseDetector.create(context)
        repeat(20) { assertTrue(detector.exists()) }

        val after = Snapshot.capture(sentinel)
        assertEquals(before, after)
        assertExpectedSentinel(after)
        println("TASK12_LEGACY_DETECTOR exists=true sentinelUnchanged=true sidecars=0")
    }

    @Test
    fun normalMaintenanceLaunchCreatesNoUserDatabaseAndEmitsNoBusinessTraffic() {
        val sentinel = context.getDatabasePath(LEGACY_DATABASE_NAME)
        val sentinelBefore = Snapshot.capture(sentinel)
        val databasesBefore = databaseDirectorySnapshot()
        val uid = context.applicationInfo.uid
        val txBefore = TrafficStats.getUidTxBytes(uid)
        val rxBefore = TrafficStats.getUidRxBytes(uid)
        drainShellCommand("logcat -c")
        var pid = -1

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { pid = android.os.Process.myPid() }
            instrumentation.waitForIdleSync()
            val resumed = drainShellCommand("dumpsys activity activities")
            assertTrue(resumed.contains("$CUTOVER_PACKAGE/com.example.account_book.MainActivity"))
        }

        assertTrue(pid > 0)
        assertEquals(databasesBefore, databaseDirectorySnapshot())
        assertEquals(sentinelBefore, Snapshot.capture(sentinel))
        assertExpectedSentinel(Snapshot.capture(sentinel))
        val txAfter = TrafficStats.getUidTxBytes(uid)
        val rxAfter = TrafficStats.getUidRxBytes(uid)
        if (txBefore >= 0 && txAfter >= 0) assertEquals(txBefore, txAfter)
        if (rxBefore >= 0 && rxAfter >= 0) assertEquals(rxBefore, rxAfter)

        val logcat = drainShellCommand("logcat -d -v brief --pid=$pid")
        listOf(
            sentinel.absolutePath,
            "account_book_secure_",
            "account_book_test_",
            "RoomDatabase",
            "SQLite",
            "SQLCipher",
            "Authorization:",
            "Bearer ",
            "refresh_token",
            "/api/auth/",
            "/api/categories",
            "FATAL EXCEPTION",
        ).forEach { forbidden ->
            assertFalse("Maintenance launch crossed the Task 12 safety boundary", logcat.contains(forbidden, true))
        }
        println("TASK12_MAINTENANCE zeroDatabase=true zeroBusinessNetwork=true safeLog=true")
    }

    private fun databaseDirectorySnapshot(): List<String> =
        context.getDatabasePath("probe").parentFile?.listFiles().orEmpty().map(File::getName).sorted()

    private fun task12DatabaseResources(): List<String> = databaseDirectorySnapshot()
        .filter { it.startsWith(UserDatabaseInstrumentationRuntime.TEST_DATABASE_PREFIX) }

    private fun task12Aliases(): List<String> {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return keyStore.aliases().toList()
            .filter { it.startsWith(SecurityAliases.TEST_ALIAS_PREFIX + "task12_") }
            .sorted()
    }

    private fun assertExpectedSentinel(snapshot: Snapshot) {
        assertEquals(EXPECTED_SENTINEL_SHA256, snapshot.sha256)
        assertEquals(40L, snapshot.length)
        assertEquals(EXPECTED_SENTINEL_MTIME, snapshot.lastModified)
        assertEquals(0, snapshot.sidecars)
    }

    private fun drainShellCommand(command: String): String {
        val descriptor: ParcelFileDescriptor = instrumentation.uiAutomation.executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(descriptor).bufferedReader().use { it.readText() }
    }

    private data class Snapshot(
        val sha256: String,
        val length: Long,
        val lastModified: Long,
        val sidecars: Int,
    ) {
        companion object {
            fun capture(file: File): Snapshot {
                assertTrue(file.isFile)
                val digest = MessageDigest.getInstance("SHA-256").digest(file.readBytes())
                return Snapshot(
                    sha256 = digest.joinToString("") { "%02x".format(it.toInt() and 0xff) },
                    length = file.length(),
                    lastModified = file.lastModified(),
                    sidecars = listOf("-wal", "-shm", "-journal").count { File(file.path + it).exists() },
                )
            }
        }
    }

    companion object {
        private const val CUTOVER_PACKAGE = "com.example.account_book.cutover"
        private const val LEGACY_DATABASE_NAME = "account_book_db"
        private const val EXPECTED_SENTINEL_SHA256 = "be1f63903d54638db8b4d9efeda58bdd7fc98bc705e528697ba0a76376dc2355"
        private const val EXPECTED_SENTINEL_MTIME = 1785651825805L
    }
}
