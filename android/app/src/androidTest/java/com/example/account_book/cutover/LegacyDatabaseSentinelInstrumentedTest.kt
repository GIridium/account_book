package com.example.account_book.cutover

import android.net.TrafficStats
import android.os.ParcelFileDescriptor
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.account_book.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class LegacyDatabaseSentinelInstrumentedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test
    fun maintenanceLaunchKeepsRetiredLegacyDatabaseAbsent() {
        assertEquals(CUTOVER_PACKAGE, context.packageName)
        val retiredDatabase = context.getDatabasePath(LEGACY_DATABASE_NAME)
        assertEquals(
            context.getDatabasePath("probe").parentFile?.canonicalFile,
            retiredDatabase.parentFile?.canonicalFile,
        )
        assertRetiredDatabaseAbsent(retiredDatabase)
        val databasesBefore = databaseDirectorySnapshot()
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

        assertRetiredDatabaseAbsent(retiredDatabase)
        assertEquals(databasesBefore, databaseDirectorySnapshot())
        val txAfter = TrafficStats.getUidTxBytes(uid)
        val rxAfter = TrafficStats.getUidRxBytes(uid)
        if (txBefore >= 0 && txAfter >= 0) assertEquals("Maintenance entry emitted network bytes", txBefore, txAfter)
        if (rxBefore >= 0 && rxAfter >= 0) assertEquals("Maintenance entry received network bytes", rxBefore, rxAfter)

        assertTrue("Activity PID was not observed", activityPid > 0)
        val logcat = drainShellCommand("logcat -d -v brief --pid=$activityPid")
        listOf(
            retiredDatabase.absolutePath,
            "Authorization:",
            "Bearer ",
            "refresh_token",
            "FATAL EXCEPTION",
            "SQLite",
            "SQLCipher",
        ).forEach { forbidden ->
            assertFalse("Maintenance entry leaked a controlled sensitive value", logcat.contains(forbidden, true))
        }
    }

    private fun assertRetiredDatabaseAbsent(database: File) {
        assertFalse("Retired legacy database was recreated", database.exists())
        listOf("-wal", "-shm", "-journal").forEach { suffix ->
            assertFalse("Retired legacy sidecar exists: $suffix", File(database.path + suffix).exists())
        }
    }

    private fun databaseDirectorySnapshot(): List<String> =
        context.getDatabasePath("probe").parentFile?.listFiles().orEmpty().map(File::getName).sorted()

    private fun drainShellCommand(command: String): String {
        val descriptor = instrumentation.uiAutomation.executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(descriptor).bufferedReader().use { it.readText() }
    }

    private companion object {
        const val CUTOVER_PACKAGE = "com.example.account_book.cutover"
        const val LEGACY_DATABASE_NAME = "account_book_db"
    }
}
