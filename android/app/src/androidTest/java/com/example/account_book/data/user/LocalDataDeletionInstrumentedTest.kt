package com.example.account_book.data.user

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class LocalDataDeletionInstrumentedTest {
    @Test
    fun deletesOnlyCurrentTestUserDatabaseSidecarsAndWrappedKey() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("com.example.account_book.cutover", context.packageName)
        val runtime = UserDatabaseManager.createForInstrumentation(context, INSTALLATION_ID)
        val current = runtime.location(USER_A)
        val other = runtime.location(USER_B)
        val legacy = context.getDatabasePath("account_book_db")
        val legacyContents = "task23-temporary-legacy-marker".toByteArray()
        val legacyMtime: Long
        try {
            runtime.manager.open(USER_A)
            runtime.manager.close()
            current.databaseFile.let { database ->
                File(database.path + "-wal").writeText("controlled-sidecar")
                File(database.path + "-shm").writeText("controlled-sidecar")
                File(database.path + "-journal").writeText("controlled-sidecar")
            }
            runtime.manager.open(USER_B)
            runtime.manager.close()
            legacy.parentFile?.mkdirs()
            legacy.writeBytes(legacyContents)
            legacyMtime = legacy.lastModified()

            runtime.manager.deleteClosedUserData(USER_A)

            val currentFiles = listOf(
                current.databaseFile,
                File(current.databaseFile.path + "-wal"),
                File(current.databaseFile.path + "-shm"),
                File(current.databaseFile.path + "-journal"),
                current.wrappedKeyFile,
            )
            assertTrue(currentFiles.none(File::exists))
            assertTrue(other.databaseFile.exists())
            assertTrue(other.wrappedKeyFile.exists())
            assertTrue(legacy.exists())
            assertTrue(legacy.readBytes().contentEquals(legacyContents))
            assertEquals(legacyMtime, legacy.lastModified())

            val reopened = runtime.manager.open(USER_A).database()
            assertTrue(reopened.transactions().findByBook("personal").isEmpty())
            assertTrue(reopened.budgets().findByBook("personal").isEmpty())
            assertTrue(reopened.syncOperations().findByBook("personal").isEmpty())
            assertTrue(reopened.conflicts().findByBook("personal").isEmpty())
            runtime.manager.close()
            assertTrue(current.databaseFile.exists())
            assertTrue(current.wrappedKeyFile.exists())
            assertTrue(other.databaseFile.exists())
            assertTrue(other.wrappedKeyFile.exists())
        } finally {
            if (legacy.exists()) assertTrue(legacy.delete())
            runtime.clearInstrumentationResources(setOf(USER_A, USER_B))
        }
        assertFalse(legacy.exists())
    }

    private companion object {
        const val INSTALLATION_ID = "00000000-0000-4000-8000-000000002310"
        const val USER_A = "00000000-0000-4000-8000-000000002311"
        const val USER_B = "00000000-0000-4000-8000-000000002312"
    }
}
