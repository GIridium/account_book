package com.example.account_book.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.util.UUID

class DeviceIdentityStoreTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun deviceIdIsStableAcrossInstancesAndRegeneratedAfterExplicitDeletion() {
        val root = temporaryFolder.newFolder("identity")
        val files = AtomicEncryptedFileStore(root, JvmAtomicFileOperations())
        val crypto = KeystoreAesGcm(InMemoryAesKeyProvider())
        val spec = SecurityAliases.testSpec(EncryptionPurpose.INSTALL_IDENTITY, "stable")

        val first = DeviceIdentityStore(files, crypto, spec).getOrCreate()
        val afterRestart = DeviceIdentityStore(files, crypto, spec).getOrCreate()
        assertEquals(first, afterRestart)
        assertEquals(4, UUID.fromString(first).version())
        assertEquals(2, UUID.fromString(first).variant())

        DeviceIdentityStore(files, crypto, spec).clear()
        val regenerated = DeviceIdentityStore(files, crypto, spec).getOrCreate()
        assertNotEquals(first, regenerated)
    }

    @Test
    fun corruptIdentityIsNotOverwrittenAndSecretsAreNotLogged() {
        val root = temporaryFolder.newFolder("identity-corrupt")
        val files = AtomicEncryptedFileStore(root, JvmAtomicFileOperations())
        val crypto = KeystoreAesGcm(InMemoryAesKeyProvider())
        val spec = SecurityAliases.testSpec(EncryptionPurpose.INSTALL_IDENTITY, "corrupt")
        val store = DeviceIdentityStore(files, crypto, spec)
        val marker = store.getOrCreate()
        val original = files.read(StoreFile.DEVICE_IDENTITY)!!
        val damaged = original.copyOf().also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() }
        files.write(StoreFile.DEVICE_IDENTITY, damaged)

        val captured = ByteArrayOutputStream()
        val previousOut = System.out
        val previousErr = System.err
        try {
            val sink = PrintStream(captured)
            System.setOut(sink)
            System.setErr(sink)
            assertStorageError(SecurityStorageError.CRYPTO_FAILURE) { store.getOrCreate() }
        } finally {
            System.setOut(previousOut)
            System.setErr(previousErr)
        }

        assertTrue(files.read(StoreFile.DEVICE_IDENTITY)!!.contentEquals(damaged))
        val output = captured.toString(Charsets.UTF_8.name())
        assertFalse(output.contains(marker))
        assertFalse(output.contains(root.absolutePath))
        assertFalse(output.contains(spec.alias))
    }
}
