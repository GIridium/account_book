package com.example.account_book.security

import android.content.Context
import android.system.Os
import android.system.OsConstants
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

internal enum class StoreFile(val fileName: String) {
    REFRESH_CREDENTIAL("refresh_credential.enc"),
    DEVICE_IDENTITY("device_identity.enc"),
    PENDING_EMAIL("pending_email.enc"),
    DATABASE_KEY_MATERIAL("database_key_material.enc"),
}

internal enum class AtomicWriteStage {
    BEFORE_TEMP_CREATE,
    AFTER_TEMP_CREATE,
    AFTER_PARTIAL_WRITE,
    BEFORE_FLUSH,
    BEFORE_FILE_SYNC,
    BEFORE_REPLACE,
    AFTER_REPLACE,
    BEFORE_DIRECTORY_SYNC,
}

internal fun interface AtomicWriteFaultInjector {
    fun before(stage: AtomicWriteStage)

    companion object {
        val NONE = AtomicWriteFaultInjector { }
    }
}

internal interface SynchronizedFileOutput : AutoCloseable {
    fun write(bytes: ByteArray, offset: Int, length: Int)
    fun flush()
    fun sync()
    override fun close()
}

internal interface AtomicFileOperations {
    fun ensureDirectory(directory: File)
    fun createTempFile(directory: File, prefix: String): File
    fun openOutput(file: File): SynchronizedFileOutput
    fun replace(source: File, target: File)
    fun syncDirectory(directory: File)
    fun delete(file: File): Boolean
}

internal object AndroidAtomicFileOperations : AtomicFileOperations {
    override fun ensureDirectory(directory: File) {
        if (!directory.isDirectory && !directory.mkdirs()) throw IllegalStateException()
    }

    override fun createTempFile(directory: File, prefix: String): File =
        File.createTempFile(prefix, ".tmp", directory)

    override fun openOutput(file: File): SynchronizedFileOutput = AndroidSynchronizedFileOutput(file)

    override fun replace(source: File, target: File) {
        Os.rename(source.absolutePath, target.absolutePath)
    }

    override fun syncDirectory(directory: File) {
        val descriptor = Os.open(directory.absolutePath, OsConstants.O_RDONLY, 0)
        try {
            Os.fsync(descriptor)
        } finally {
            Os.close(descriptor)
        }
    }

    override fun delete(file: File): Boolean = !file.exists() || file.delete()
}

private class AndroidSynchronizedFileOutput(file: File) : SynchronizedFileOutput {
    private val output = FileOutputStream(file)

    override fun write(bytes: ByteArray, offset: Int, length: Int) = output.write(bytes, offset, length)
    override fun flush() = output.flush()
    override fun sync() = output.fd.sync()
    override fun close() = output.close()
}

internal class AtomicEncryptedFileStore(
    private val directory: File,
    private val operations: AtomicFileOperations,
    private val faults: AtomicWriteFaultInjector = AtomicWriteFaultInjector.NONE,
) {
    fun write(target: StoreFile, contents: ByteArray) {
        if (contents.size > MAX_FILE_BYTES) throw SecurityStorageException(SecurityStorageError.INVALID_FORMAT)
        var temporary: File? = null
        var output: SynchronizedFileOutput? = null
        var replaced = false
        try {
            operations.ensureDirectory(directory)
            faults.before(AtomicWriteStage.BEFORE_TEMP_CREATE)
            temporary = operations.createTempFile(directory, ".${target.fileName}.tmp.")
            faults.before(AtomicWriteStage.AFTER_TEMP_CREATE)
            output = operations.openOutput(temporary)

            val firstWrite = minOf(contents.size, WRITE_CHUNK_BYTES)
            if (firstWrite > 0) output.write(contents, 0, firstWrite)
            faults.before(AtomicWriteStage.AFTER_PARTIAL_WRITE)
            var offset = firstWrite
            while (offset < contents.size) {
                val length = minOf(WRITE_CHUNK_BYTES, contents.size - offset)
                output.write(contents, offset, length)
                offset += length
            }

            faults.before(AtomicWriteStage.BEFORE_FLUSH)
            output.flush()
            faults.before(AtomicWriteStage.BEFORE_FILE_SYNC)
            output.sync()
            output.close()
            output = null

            faults.before(AtomicWriteStage.BEFORE_REPLACE)
            operations.replace(temporary, targetFile(target))
            replaced = true
            faults.before(AtomicWriteStage.AFTER_REPLACE)
            faults.before(AtomicWriteStage.BEFORE_DIRECTORY_SYNC)
            operations.syncDirectory(directory)
        } catch (failure: SecurityStorageException) {
            throw failure
        } catch (_: Throwable) {
            throw SecurityStorageException(
                if (replaced) SecurityStorageError.PUBLISH_UNCERTAIN else SecurityStorageError.IO_FAILURE,
            )
        } finally {
            try {
                output?.close()
            } catch (_: Throwable) {
                // The operation already fails safely; no exception detail is exposed.
            }
            temporary?.let { temp ->
                try {
                    operations.delete(temp)
                } catch (_: Throwable) {
                    // A failed write remains failed. Callers never receive a success result here.
                }
            }
        }
    }

    fun read(target: StoreFile): ByteArray? {
        val file = targetFile(target)
        if (!file.exists()) return null
        val length = file.length()
        if (length !in 0..MAX_FILE_BYTES.toLong()) throw SecurityStorageException(SecurityStorageError.INVALID_FORMAT)
        return try {
            FileInputStream(file).use { input ->
                val result = ByteArray(length.toInt())
                var offset = 0
                while (offset < result.size) {
                    val count = input.read(result, offset, result.size - offset)
                    if (count < 0) throw SecurityStorageException(SecurityStorageError.INVALID_FORMAT)
                    offset += count
                }
                if (input.read() != -1) throw SecurityStorageException(SecurityStorageError.INVALID_FORMAT)
                result
            }
        } catch (failure: SecurityStorageException) {
            throw failure
        } catch (_: Throwable) {
            throw SecurityStorageException(SecurityStorageError.IO_FAILURE)
        }
    }

    fun delete(target: StoreFile) {
        try {
            if (!operations.delete(targetFile(target))) throw IllegalStateException()
        } catch (_: Throwable) {
            throw SecurityStorageException(SecurityStorageError.IO_FAILURE)
        }
    }

    fun exists(target: StoreFile): Boolean = targetFile(target).isFile

    private fun targetFile(target: StoreFile): File = File(directory, target.fileName)

    companion object {
        private const val MAX_FILE_BYTES = 2 * 1024 * 1024
        private const val WRITE_CHUNK_BYTES = 4096

        fun inNoBackupDirectory(context: Context): AtomicEncryptedFileStore {
            val root = File(context.noBackupFilesDir, "security")
            val noBackup = context.noBackupFilesDir.canonicalFile
            val canonicalRoot = root.canonicalFile
            if (canonicalRoot.parentFile != noBackup) throw SecurityStorageException(SecurityStorageError.IO_FAILURE)
            return AtomicEncryptedFileStore(canonicalRoot, AndroidAtomicFileOperations)
        }
    }
}
