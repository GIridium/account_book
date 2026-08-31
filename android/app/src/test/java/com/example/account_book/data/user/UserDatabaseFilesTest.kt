package com.example.account_book.data.user

import com.example.account_book.security.SecurityStorageError
import com.example.account_book.security.SecurityStorageException
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.nio.file.Files

class UserDatabaseFilesTest {
    private val roots = mutableListOf<File>()

    @After
    fun removeTemporaryRoots() {
        roots.forEach(File::deleteRecursively)
    }

    @Test
    fun installationIdentityAndCanonicalUserIdDeriveStableOpaqueFiles() {
        val root = newRoot()
        val files = UserDatabaseFiles(
            databaseDirectory = File(root, "databases"),
            wrappedKeyDirectory = File(root, "wrapped"),
            installationIdentity = INSTALLATION_A,
            databasePrefix = TEST_PREFIX,
        )

        val first = files.resolve(USER_A)
        val second = files.resolve(USER_A)

        assertEquals(first, second)
        assertEquals(USER_A, first.canonicalUserId)
        assertTrue(first.databaseFile.name.matches(Regex("account_book_test_task12_[0-9a-f]{64}\\.db")))
        assertTrue(first.wrappedKeyDirectory.name.matches(Regex("[0-9a-f]{64}")))
        assertEquals("database_key_material.enc", first.wrappedKeyFile.name)
        listOf(first.databaseFile.path, first.wrappedKeyDirectory.path, first.wrappedKeyFile.path).forEach { path ->
            assertFalse(path.contains(USER_A, ignoreCase = true))
            assertFalse(path.contains("person@example.invalid", ignoreCase = true))
        }
    }

    @Test
    fun canonicalDecimalBoundaryUsersResolveToStableOpaqueLocations() {
        val root = newRoot()
        val files = UserDatabaseFiles(
            File(root, "databases"),
            File(root, "wrapped"),
            INSTALLATION_A,
            TEST_PREFIX,
        )

        listOf("1", "123", Long.MAX_VALUE.toString()).forEach { userId ->
            val first = files.resolve(userId)
            val second = files.resolve(userId)
            assertEquals(userId, first.canonicalUserId)
            assertEquals(first, second)
            assertTrue(first.databaseFile.name.matches(Regex("account_book_test_task12_[0-9a-f]{64}\\.db")))
            assertTrue(first.wrappedKeyDirectory.name.matches(Regex("[0-9a-f]{64}")))
            assertNotEquals("$TEST_PREFIX$userId.db", first.databaseFile.name)
            assertNotEquals(userId, first.wrappedKeyDirectory.name)
        }
    }

    @Test
    fun usersAndInstallationsHaveIndependentOpaqueLocations() {
        val root = newRoot()
        val firstInstallation = UserDatabaseFiles(
            File(root, "databases"),
            File(root, "wrapped"),
            INSTALLATION_A,
            TEST_PREFIX,
        )
        val secondInstallation = UserDatabaseFiles(
            File(root, "databases"),
            File(root, "wrapped"),
            INSTALLATION_B,
            TEST_PREFIX,
        )

        assertNotEquals(firstInstallation.resolve(USER_A).ownerKey, firstInstallation.resolve(USER_B).ownerKey)
        assertNotEquals(firstInstallation.resolve(USER_A).ownerKey, secondInstallation.resolve(USER_A).ownerKey)
        assertNotEquals(firstInstallation.resolve(USER_A).databaseFile, firstInstallation.resolve(USER_B).databaseFile)
    }

    @Test
    fun rejectsNonCanonicalUserAndInstallationIdentities() {
        val root = newRoot()
        val files = UserDatabaseFiles(
            File(root, "databases"),
            File(root, "wrapped"),
            INSTALLATION_A,
            TEST_PREFIX,
        )

        listOf("", "0", "01", "+1", "-1", " 1", "1 ", "1.0", "1e1", "１２３", "9223372036854775808")
            .forEach { candidate -> assertInvalid { files.resolve(candidate) } }
        assertInvalid { files.resolve("00000000-0000-4000-8000-000000000009") }
        assertInvalid { files.resolve("person@example.invalid") }
        assertInvalid {
            UserDatabaseFiles(
                File(root, "databases"),
                File(root, "wrapped"),
                INSTALLATION_A.uppercase(),
                TEST_PREFIX,
            )
        }
    }

    @Test
    fun rejectsUnapprovedPrefixesAndOverlappingRoots() {
        val root = newRoot()
        assertInvalid {
            UserDatabaseFiles(File(root, "databases"), File(root, "wrapped"), INSTALLATION_A, "user_")
        }
        assertInvalid {
            UserDatabaseFiles(File(root, "same"), File(root, "same"), INSTALLATION_A, TEST_PREFIX)
        }
    }

    private fun newRoot(): File = Files.createTempDirectory("task12_files_").toFile().also(roots::add)

    private fun assertInvalid(block: () -> Unit) {
        try {
            block()
            fail("Expected invalid database file policy input")
        } catch (failure: SecurityStorageException) {
            assertEquals(SecurityStorageError.INVALID_FORMAT, failure.error)
        }
    }

    companion object {
        private const val TEST_PREFIX = "account_book_test_task12_"
        private const val INSTALLATION_A = "abcdefab-cdef-4abc-8def-abcdefabc201"
        private const val INSTALLATION_B = "abcdefab-cdef-4abc-8def-abcdefabc202"
        private const val USER_A = "2512101"
        private const val USER_B = "2512102"
    }
}
