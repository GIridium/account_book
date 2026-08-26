package com.example.account_book.data.user

import android.net.TrafficStats
import android.os.ParcelFileDescriptor
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.account_book.MainActivity
import com.example.account_book.security.SecurityAliases
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import java.security.KeyStore
import java.security.MessageDigest

@RunWith(AndroidJUnit4::class)
class LegacyDatabaseIsolationInstrumentedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Before
    fun proveRetiredMarkerAndTaskResourcesAreAbsent() {
        assertEquals(CUTOVER_PACKAGE, context.packageName)
        assertRetiredDatabaseAbsent()
        assertEquals(emptyList<String>(), task12DatabaseResources())
        assertFalse(File(context.noBackupFilesDir, UserDatabaseInstrumentationRuntime.TEST_WRAPPED_KEY_DIRECTORY).exists())
        assertEquals(emptyList<String>(), task12Aliases())
    }

    @Test
    fun detectorObservesOnlyTemporaryCutoverMarkerWithoutChangingIt() {
        val marker = context.getDatabasePath(LEGACY_DATABASE_NAME)
        val directory = requireNotNull(marker.parentFile)
        assertTrue(directory.isDirectory || directory.mkdirs())
        try {
            FileOutputStream(marker, false).use { output ->
                output.write(TEMPORARY_MARKER)
                output.flush()
                output.fd.sync()
            }
            val before = Snapshot.capture(marker)
            assertArrayEquals(EXPECTED_MARKER_SHA, before.sha256)
            assertEquals(TEMPORARY_MARKER.size.toLong(), before.length)
            assertEquals(0, before.sidecars)

            val detector = LegacyDatabaseDetector.create(context)
            repeat(20) { assertTrue(detector.exists()) }

            assertEquals(before, Snapshot.capture(marker))
        } finally {
            listOf("-wal", "-shm", "-journal").forEach { suffix ->
                val sidecar = File(marker.path + suffix)
                val existed = sidecar.exists()
                if (existed) assertTrue(sidecar.delete())
                assertFalse("Detector created a legacy sidecar", existed)
            }
            if (marker.exists()) assertTrue("Temporary Cutover marker cleanup failed", marker.delete())
        }
        assertRetiredDatabaseAbsent()
    }

    @Test
    fun normalMaintenanceLaunchKeepsRetiredDatabaseAbsentAndEmitsNoBusinessTraffic() {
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
        assertRetiredDatabaseAbsent()
        val txAfter = TrafficStats.getUidTxBytes(uid)
        val rxAfter = TrafficStats.getUidRxBytes(uid)
        if (txBefore >= 0 && txAfter >= 0) assertEquals(txBefore, txAfter)
        if (rxBefore >= 0 && rxAfter >= 0) assertEquals(rxBefore, rxAfter)

        val logcat = drainShellCommand("logcat -d -v brief --pid=$pid")
        listOf(
            context.getDatabasePath(LEGACY_DATABASE_NAME).absolutePath,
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
            assertFalse("Maintenance launch crossed the retired-marker boundary", logcat.contains(forbidden, true))
        }
    }

    private fun assertRetiredDatabaseAbsent() {
        val marker = context.getDatabasePath(LEGACY_DATABASE_NAME)
        assertFalse(marker.exists())
        listOf("-wal", "-shm", "-journal").forEach { assertFalse(File(marker.path + it).exists()) }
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

    private fun drainShellCommand(command: String): String {
        val descriptor = instrumentation.uiAutomation.executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(descriptor).bufferedReader().use { it.readText() }
    }

    private class Snapshot(
        val sha256: ByteArray,
        val length: Long,
        val lastModified: Long,
        val sidecars: Int,
    ) {
        override fun equals(other: Any?): Boolean = other is Snapshot &&
            sha256.contentEquals(other.sha256) && length == other.length &&
            lastModified == other.lastModified && sidecars == other.sidecars

        override fun hashCode(): Int = sha256.contentHashCode()

        companion object {
            fun capture(file: File) = Snapshot(
                sha256 = MessageDigest.getInstance("SHA-256").digest(file.readBytes()),
                length = file.length(),
                lastModified = file.lastModified(),
                sidecars = listOf("-wal", "-shm", "-journal").count { File(file.path + it).exists() },
            )
        }
    }

    private companion object {
        const val CUTOVER_PACKAGE = "com.example.account_book.cutover"
        const val LEGACY_DATABASE_NAME = "account_book_db"
        val TEMPORARY_MARKER = "account-book-task19-temporary-marker\n".toByteArray(Charsets.UTF_8)
        val EXPECTED_MARKER_SHA: ByteArray = MessageDigest.getInstance("SHA-256").digest(TEMPORARY_MARKER)
    }
}
