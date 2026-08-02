package com.example.account_book.cutover

import android.net.TrafficStats
import android.os.ParcelFileDescriptor
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.account_book.MainActivity
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

@RunWith(AndroidJUnit4::class)
class LegacyDatabaseSentinelInstrumentedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test
    fun maintenanceLaunchLeavesThePersistentLegacyDatabaseSentinelUntouched() {
        assertEquals(CUTOVER_PACKAGE, context.packageName)
        val sentinel = context.getDatabasePath(LEGACY_DATABASE_NAME)
        assertEquals(context.getDatabasePath("probe").parentFile?.canonicalFile, sentinel.parentFile?.canonicalFile)
        if (!sentinel.exists()) {
            val databaseDirectory = requireNotNull(sentinel.parentFile)
            assertTrue(
                "Unable to create the Cutover databases directory",
                databaseDirectory.isDirectory || databaseDirectory.mkdirs(),
            )
            FileOutputStream(sentinel, false).use { output ->
                output.write(SENTINEL_BYTES)
                output.flush()
                output.fd.sync()
            }
        }

        assertTrue("Cutover sentinel must be a regular file", sentinel.isFile)
        assertArrayEquals(EXPECTED_SENTINEL_SHA256, sha256(sentinel))
        assertEquals(SENTINEL_BYTES.size.toLong(), sentinel.length())
        assertNoSidecars(sentinel)
        val before = Snapshot.capture(sentinel)
        val uid = context.applicationInfo.uid
        val txBefore = TrafficStats.getUidTxBytes(uid)
        val rxBefore = TrafficStats.getUidRxBytes(uid)
        drainShellCommand("logcat -c")

        var activityPid = -1
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activityPid = android.os.Process.myPid() }
            scenario.recreate()
            instrumentation.waitForIdleSync()
        }

        val after = Snapshot.capture(sentinel)
        assertEquals(before, after)
        assertNoSidecars(sentinel)
        val txAfter = TrafficStats.getUidTxBytes(uid)
        val rxAfter = TrafficStats.getUidRxBytes(uid)
        if (txBefore >= 0 && txAfter >= 0) assertEquals("Maintenance entry emitted network bytes", txBefore, txAfter)
        if (rxBefore >= 0 && rxAfter >= 0) assertEquals("Maintenance entry received network bytes", rxBefore, rxAfter)

        assertTrue("Activity PID was not observed", activityPid > 0)
        val logcat = drainShellCommand("logcat -d -v brief --pid=$activityPid")
        listOf(
            sentinel.absolutePath,
            SENTINEL_BYTES.toString(Charsets.UTF_8),
            "Authorization:",
            "Bearer ",
            "refresh_token",
            "FATAL EXCEPTION",
            "SQLite",
            "SQLCipher",
        ).forEach { forbidden ->
            assertFalse("Maintenance entry leaked a controlled sensitive value", logcat.contains(forbidden, ignoreCase = true))
        }

        println(
            "TASK11A_SENTINEL sha256=${before.sha256Hex} length=${before.length} " +
                "mtime=${before.lastModified} sidecars=0 unchanged=true",
        )
    }

    private fun assertNoSidecars(sentinel: File) {
        listOf("-wal", "-shm", "-journal").forEach { suffix ->
            assertFalse("Legacy sentinel sidecar exists: $suffix", File(sentinel.path + suffix).exists())
        }
    }

    private fun sha256(file: File): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(file.readBytes())

    private fun drainShellCommand(command: String): String {
        val descriptor: ParcelFileDescriptor = instrumentation.uiAutomation.executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(descriptor).bufferedReader().use { it.readText() }
    }

    private data class Snapshot(
        val sha256Hex: String,
        val length: Long,
        val lastModified: Long,
    ) {
        companion object {
            fun capture(file: File): Snapshot {
                val hash = MessageDigest.getInstance("SHA-256").digest(file.readBytes())
                return Snapshot(
                    sha256Hex = hash.joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) },
                    length = file.length(),
                    lastModified = file.lastModified(),
                )
            }
        }
    }

    companion object {
        private const val CUTOVER_PACKAGE = "com.example.account_book.cutover"
        private const val LEGACY_DATABASE_NAME = "account_book_db"
        private val SENTINEL_BYTES = "account-book-cutover-legacy-sentinel-v1\n".toByteArray(Charsets.UTF_8)
        private val EXPECTED_SENTINEL_SHA256 = MessageDigest.getInstance("SHA-256").digest(SENTINEL_BYTES)
    }
}
