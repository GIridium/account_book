package com.example.account_book.acceptance

import android.net.TrafficStats
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.account_book.MainActivity
import com.example.account_book.data.user.UserDatabaseInstrumentationRuntime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.KeyStore

@RunWith(AndroidJUnit4::class)
class AndroidAuthInstrumentedAcceptanceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun signedOutColdLaunchKeepsLegacyAndUserDatabasesClosedWithNoAutomaticTraffic() {
        assertEquals(CUTOVER_PACKAGE, context.packageName)
        val before = context.databaseList().sorted()
        assertFalse(before.contains(LEGACY_DATABASE))
        assertFalse(before.any { it.startsWith(PRODUCTION_DATABASE_PREFIX) || it.startsWith(TEST_DATABASE_PREFIX) })
        val uid = context.applicationInfo.uid
        val txBefore = TrafficStats.getUidTxBytes(uid)
        val rxBefore = TrafficStats.getUidRxBytes(uid)

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.recreate()
        }

        assertEquals(before, context.databaseList().sorted())
        val txAfter = TrafficStats.getUidTxBytes(uid)
        val rxAfter = TrafficStats.getUidRxBytes(uid)
        if (txBefore >= 0 && txAfter >= 0) assertEquals(txBefore, txAfter)
        if (rxBefore >= 0 && rxAfter >= 0) assertEquals(rxBefore, rxAfter)
        assertFalse(File(context.noBackupFilesDir, UserDatabaseInstrumentationRuntime.TEST_WRAPPED_KEY_DIRECTORY).exists())
        val aliases = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.aliases().toList()
        assertFalse(aliases.any { it.startsWith("account_book_test_task12_") })
    }

    private companion object {
        const val CUTOVER_PACKAGE = "com.example.account_book.cutover"
        const val LEGACY_DATABASE = "account_book_db"
        const val PRODUCTION_DATABASE_PREFIX = "account_book_secure_"
        const val TEST_DATABASE_PREFIX = "account_book_test_"
    }
}
