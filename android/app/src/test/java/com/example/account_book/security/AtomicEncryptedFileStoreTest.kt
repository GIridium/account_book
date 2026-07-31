package com.example.account_book.security

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

class AtomicEncryptedFileStoreTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun everyPrePublishFaultPreservesReadableOldCiphertextAndCleansTemp() {
        val oldValue = "old-encrypted-value".toByteArray()
        val newValue = ByteArray(9000) { (it % 251).toByte() }
        val prePublishFaults = listOf(
            AtomicWriteStage.BEFORE_TEMP_CREATE,
            AtomicWriteStage.AFTER_TEMP_CREATE,
            AtomicWriteStage.AFTER_PARTIAL_WRITE,
            AtomicWriteStage.BEFORE_FLUSH,
            AtomicWriteStage.BEFORE_FILE_SYNC,
            AtomicWriteStage.BEFORE_REPLACE,
        )

        prePublishFaults.forEach { stage ->
            val root = temporaryFolder.newFolder(stage.name.lowercase())
            val normalStore = newStore(root)
            normalStore.write(StoreFile.REFRESH_CREDENTIAL, oldValue)
            val failingStore = newStore(root, ThrowAtStage(stage))

            assertStorageError(SecurityStorageError.IO_FAILURE) {
                failingStore.write(StoreFile.REFRESH_CREDENTIAL, newValue)
            }

            assertArrayEquals(oldValue, normalStore.read(StoreFile.REFRESH_CREDENTIAL))
            assertNoTemporaryFiles(root)
        }
    }

    @Test
    fun replaceFailurePreservesOldAndSuccessfulReplaceIsTheOnlyVisibleTransition() {
        val root = temporaryFolder.newFolder("replace")
        val oldValue = "old-ciphertext".toByteArray()
        val newValue = "new-ciphertext".toByteArray()
        val good = newStore(root)
        good.write(StoreFile.REFRESH_CREDENTIAL, oldValue)

        val failingOperations = JvmAtomicFileOperations(JvmOperationFailure.REPLACE)
        val failing = AtomicEncryptedFileStore(root, failingOperations)
        assertStorageError(SecurityStorageError.IO_FAILURE) {
            failing.write(StoreFile.REFRESH_CREDENTIAL, newValue)
        }
        assertArrayEquals(oldValue, good.read(StoreFile.REFRESH_CREDENTIAL))
        assertNoTemporaryFiles(root)

        good.write(StoreFile.REFRESH_CREDENTIAL, newValue)
        assertArrayEquals(newValue, good.read(StoreFile.REFRESH_CREDENTIAL))
        assertNoTemporaryFiles(root)
    }

    @Test
    fun createFlushAndFileSyncOperationFailuresPreserveOldCiphertext() {
        listOf(
            JvmOperationFailure.CREATE_TEMP,
            JvmOperationFailure.FLUSH,
            JvmOperationFailure.FILE_SYNC,
        ).forEach { operationFailure ->
            val root = temporaryFolder.newFolder("operation_${operationFailure.name.lowercase()}")
            val good = newStore(root)
            val oldValue = "old-operation-value".toByteArray()
            good.write(StoreFile.REFRESH_CREDENTIAL, oldValue)
            val failing = AtomicEncryptedFileStore(root, JvmAtomicFileOperations(operationFailure))

            assertStorageError(SecurityStorageError.IO_FAILURE) {
                failing.write(StoreFile.REFRESH_CREDENTIAL, "new-operation-value".toByteArray())
            }

            assertArrayEquals(oldValue, good.read(StoreFile.REFRESH_CREDENTIAL))
            assertNoTemporaryFiles(root)
        }
    }

    @Test
    fun failureAfterAtomicReplaceReportsUncertainButLeavesCompleteNewValue() {
        val root = temporaryFolder.newFolder("uncertain")
        val oldValue = "old".toByteArray()
        val newValue = "new-complete-value".toByteArray()
        val good = newStore(root)
        good.write(StoreFile.REFRESH_CREDENTIAL, oldValue)
        val uncertain = newStore(root, ThrowAtStage(AtomicWriteStage.AFTER_REPLACE))

        assertStorageError(SecurityStorageError.PUBLISH_UNCERTAIN) {
            uncertain.write(StoreFile.REFRESH_CREDENTIAL, newValue)
        }

        assertArrayEquals(newValue, good.read(StoreFile.REFRESH_CREDENTIAL))
        assertNoTemporaryFiles(root)
    }

    @Test
    fun directorySyncFailureAfterReplaceReportsUncertainAndLeavesCompleteNewValue() {
        val root = temporaryFolder.newFolder("directory-sync")
        val good = newStore(root)
        good.write(StoreFile.REFRESH_CREDENTIAL, "old".toByteArray())
        val failing = AtomicEncryptedFileStore(
            root,
            JvmAtomicFileOperations(JvmOperationFailure.DIRECTORY_SYNC),
        )

        assertStorageError(SecurityStorageError.PUBLISH_UNCERTAIN) {
            failing.write(StoreFile.REFRESH_CREDENTIAL, "new-after-rename".toByteArray())
        }

        assertArrayEquals("new-after-rename".toByteArray(), good.read(StoreFile.REFRESH_CREDENTIAL))
        assertNoTemporaryFiles(root)
    }

    @Test
    fun clearOnlyAffectsTheNamedFile() {
        val root = temporaryFolder.newFolder("clear")
        val store = newStore(root)
        store.write(StoreFile.REFRESH_CREDENTIAL, byteArrayOf(1))
        store.write(StoreFile.DEVICE_IDENTITY, byteArrayOf(2))

        store.delete(StoreFile.REFRESH_CREDENTIAL)

        assertFalse(store.exists(StoreFile.REFRESH_CREDENTIAL))
        assertTrue(store.exists(StoreFile.DEVICE_IDENTITY))
        assertArrayEquals(byteArrayOf(2), store.read(StoreFile.DEVICE_IDENTITY))
    }

    private fun newStore(
        root: File,
        injector: AtomicWriteFaultInjector = AtomicWriteFaultInjector.NONE,
    ) = AtomicEncryptedFileStore(root, JvmAtomicFileOperations(), injector)

    private fun assertNoTemporaryFiles(root: File) {
        assertEquals(emptyList<String>(), root.listFiles().orEmpty().filter { it.name.contains(".tmp.") }.map { it.name })
    }
}

internal class ThrowAtStage(private val target: AtomicWriteStage) : AtomicWriteFaultInjector {
    override fun before(stage: AtomicWriteStage) {
        if (stage == target) throw IllegalStateException("injected")
    }
}

internal enum class JvmOperationFailure {
    CREATE_TEMP,
    FLUSH,
    FILE_SYNC,
    REPLACE,
    DIRECTORY_SYNC,
}

internal class JvmAtomicFileOperations(
    private val failure: JvmOperationFailure? = null,
) : AtomicFileOperations {
    override fun ensureDirectory(directory: File) {
        check(directory.isDirectory || directory.mkdirs())
    }

    override fun createTempFile(directory: File, prefix: String): File {
        if (failure == JvmOperationFailure.CREATE_TEMP) throw IllegalStateException("injected")
        return File.createTempFile(prefix, ".tmp", directory)
    }

    override fun openOutput(file: File): SynchronizedFileOutput = JvmSynchronizedFileOutput(file, failure)

    override fun replace(source: File, target: File) {
        if (failure == JvmOperationFailure.REPLACE) throw IllegalStateException("injected")
        Files.move(
            source.toPath(),
            target.toPath(),
            StandardCopyOption.ATOMIC_MOVE,
            StandardCopyOption.REPLACE_EXISTING,
        )
    }

    override fun syncDirectory(directory: File) {
        if (failure == JvmOperationFailure.DIRECTORY_SYNC) throw IllegalStateException("injected")
    }

    override fun delete(file: File): Boolean = !file.exists() || file.delete()
}

private class JvmSynchronizedFileOutput(
    file: File,
    private val failure: JvmOperationFailure?,
) : SynchronizedFileOutput {
    private val output = FileOutputStream(file)

    override fun write(bytes: ByteArray, offset: Int, length: Int) = output.write(bytes, offset, length)
    override fun flush() {
        if (failure == JvmOperationFailure.FLUSH) throw IllegalStateException("injected")
        output.flush()
    }

    override fun sync() {
        if (failure == JvmOperationFailure.FILE_SYNC) throw IllegalStateException("injected")
        output.fd.sync()
    }
    override fun close() = output.close()
}
