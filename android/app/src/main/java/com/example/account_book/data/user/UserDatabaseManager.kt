package com.example.account_book.data.user

import android.content.Context
import android.os.Process
import androidx.room.Room
import androidx.room.withTransaction
import com.example.account_book.SqlCipherLoggingPolicy
import com.example.account_book.data.user.entity.BookEntity
import com.example.account_book.security.AndroidAtomicFileOperations
import com.example.account_book.security.AndroidKeystoreKeyProvider
import com.example.account_book.security.AtomicEncryptedFileStore
import com.example.account_book.security.DatabaseKeyFileStoreFactory
import com.example.account_book.security.DatabaseKeyDeletion
import com.example.account_book.security.DatabaseKeyProvider
import com.example.account_book.security.DatabaseKeyStore
import com.example.account_book.security.DeviceIdentityStore
import com.example.account_book.security.DiagnosticCategory
import com.example.account_book.security.KeystoreAesGcm
import com.example.account_book.security.SafeDiagnosticLogger
import com.example.account_book.security.SecurityAliases
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.zetetic.database.Logger
import net.zetetic.database.NoopTarget
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import java.io.File

internal enum class DatabaseLifecycleEvent {
    HANDLE_REVOKED,
    DATABASE_CLOSED,
    FACTORY_PASSPHRASE_CLEARED,
    REFERENCES_CLEARED,
    DATABASE_OPENING,
    HANDLE_PUBLISHED,
}

internal fun interface UserDatabaseLifecycleObserver {
    fun onEvent(event: DatabaseLifecycleEvent)

    companion object {
        val NONE = UserDatabaseLifecycleObserver { }
    }
}

internal interface ManagedUserDatabaseSession {
    val database: UserDatabase?
    suspend fun initializePersonalBook()
    fun closeDatabase()
    fun clearFactoryPassphrase()
}

internal fun interface ManagedUserDatabaseOpener {
    suspend fun open(
        location: UserDatabaseLocation,
        factoryPassphrase: ByteArray,
    ): ManagedUserDatabaseSession
}

internal class UserDatabaseManager(
    private val files: UserDatabaseFiles,
    private val keys: DatabaseKeyProvider,
    private val opener: ManagedUserDatabaseOpener,
    private val keyDeletion: DatabaseKeyDeletion? = keys as? DatabaseKeyDeletion,
    private val lifecycleObserver: UserDatabaseLifecycleObserver = UserDatabaseLifecycleObserver.NONE,
    private val diagnostic: (DiagnosticCategory) -> Unit = { category ->
        when (category) {
            DiagnosticCategory.USER_DATABASE_OPEN_FAILED ->
                SafeDiagnosticLogger.record(DiagnosticCategory.USER_DATABASE_OPEN_FAILED)
            DiagnosticCategory.USER_DATABASE_CLOSE_FAILED ->
                SafeDiagnosticLogger.record(DiagnosticCategory.USER_DATABASE_CLOSE_FAILED)
            else -> error("UNSUPPORTED_USER_DATABASE_DIAGNOSTIC")
        }
    },
) {
    private val mutex = Mutex()
    private var active: ActiveDatabase? = null
    private var destroyed = false

    suspend fun open(userId: String): UserDatabaseHandle = mutex.withLock {
        check(!destroyed) { "USER_DATABASE_MANAGER_DESTROYED" }
        val location = files.resolve(userId)
        active?.takeIf { it.location.canonicalUserId == location.canonicalUserId }?.let { return@withLock it.handle }
        closeActiveLocked()
        openLocked(location)
    }

    suspend fun close() = mutex.withLock {
        closeActiveLocked()
    }

    suspend fun destroy() = mutex.withLock {
        try {
            closeActiveLocked()
        } finally {
            destroyed = true
        }
    }

    suspend fun deleteClosedUserData(userId: String) = mutex.withLock {
        check(!destroyed) { "USER_DATABASE_MANAGER_DESTROYED" }
        check(active == null) { "USER_DATABASE_MUST_BE_CLOSED" }
        val targets = files.deletionTargets(userId)
        val keyDeleter = checkNotNull(keyDeletion) { "DATABASE_KEY_DELETION_UNAVAILABLE" }
        validateDeletionBoundary(targets)
        try {
            targets.databaseFiles.forEach { file ->
                if (file.exists() && (!file.isFile || !file.delete())) throw IllegalStateException()
            }
            if (targets.databaseFiles.any(File::exists)) throw IllegalStateException()
        } catch (_: Throwable) {
            throw IllegalStateException("USER_DATABASE_DELETE_FAILED")
        }
        try {
            keyDeleter.deleteRecord(targets.location)
            val keyDirectory = targets.location.wrappedKeyDirectory
            keyDirectory.listFiles()?.forEach { file ->
                if (!isApprovedAtomicTemporary(file, targets.location.wrappedKeyFile) || !file.delete()) {
                    throw IllegalStateException()
                }
            }
            if (targets.location.wrappedKeyFile.exists()) throw IllegalStateException()
            if (keyDirectory.exists() && keyDirectory.listFiles()?.isEmpty() == true && !keyDirectory.delete()) {
                throw IllegalStateException()
            }
        } catch (_: Throwable) {
            throw IllegalStateException("USER_DATABASE_KEY_DELETE_FAILED")
        }
    }

    internal fun activeUserIdForTest(): String? = active?.location?.canonicalUserId

    internal fun activeHandleCountForTest(): Int = if (active == null) 0 else 1

    private suspend fun openLocked(location: UserDatabaseLocation): UserDatabaseHandle {
        lifecycleObserver.onEvent(DatabaseLifecycleEvent.DATABASE_OPENING)
        var rawKey: ByteArray? = null
        var factoryPassphrase: ByteArray? = null
        var session: ManagedUserDatabaseSession? = null
        try {
            rawKey = keys.loadOrCreate(location)
            if (rawKey.size != DatabaseKeyStore.DATABASE_KEY_BYTES) throw IllegalStateException()
            factoryPassphrase = rawKey.copyOf()
            rawKey.fill(0)
            rawKey = null
            session = opener.open(location, factoryPassphrase)
            factoryPassphrase = null
            session.initializePersonalBook()
            val handle = UserDatabaseHandle(location.canonicalUserId, session.database)
            active = ActiveDatabase(location, handle, session)
            lifecycleObserver.onEvent(DatabaseLifecycleEvent.HANDLE_PUBLISHED)
            return handle
        } catch (_: Throwable) {
            rawKey?.fill(0)
            factoryPassphrase?.fill(0)
            session?.let(::closeFailedSession)
            diagnostic(DiagnosticCategory.USER_DATABASE_OPEN_FAILED)
            throw IllegalStateException("USER_DATABASE_OPEN_FAILED")
        }
    }

    private fun closeActiveLocked() {
        val current = active ?: return
        var failed = false
        current.handle.revoke()
        lifecycleObserver.onEvent(DatabaseLifecycleEvent.HANDLE_REVOKED)
        try {
            current.session.closeDatabase()
        } catch (_: Throwable) {
            failed = true
        } finally {
            lifecycleObserver.onEvent(DatabaseLifecycleEvent.DATABASE_CLOSED)
        }
        try {
            current.session.clearFactoryPassphrase()
        } catch (_: Throwable) {
            failed = true
        } finally {
            lifecycleObserver.onEvent(DatabaseLifecycleEvent.FACTORY_PASSPHRASE_CLEARED)
            active = null
            lifecycleObserver.onEvent(DatabaseLifecycleEvent.REFERENCES_CLEARED)
        }
        if (failed) {
            diagnostic(DiagnosticCategory.USER_DATABASE_CLOSE_FAILED)
            throw IllegalStateException("USER_DATABASE_CLOSE_FAILED")
        }
    }

    private fun closeFailedSession(session: ManagedUserDatabaseSession) {
        try {
            session.closeDatabase()
        } catch (_: Throwable) {
            // A failed open remains failed and no exception details are emitted.
        }
        try {
            session.clearFactoryPassphrase()
        } catch (_: Throwable) {
            // A failed open remains failed and no exception details are emitted.
        }
    }

    private fun validateDeletionBoundary(targets: UserDatabaseDeletionTargets) {
        val location = targets.location
        targets.databaseFiles.forEach { file ->
            check(file.parentFile == files.databaseRootForTest()) { "USER_DATABASE_DELETE_BOUNDARY" }
        }
        val keyDirectory = location.wrappedKeyDirectory
        check(keyDirectory.parentFile == files.wrappedKeyRootForTest()) { "USER_DATABASE_DELETE_BOUNDARY" }
        keyDirectory.listFiles()?.forEach { file ->
            check(file == location.wrappedKeyFile || isApprovedAtomicTemporary(file, location.wrappedKeyFile)) {
                "USER_DATABASE_DELETE_BOUNDARY"
            }
            check(file.isFile) { "USER_DATABASE_DELETE_BOUNDARY" }
        }
    }

    private fun isApprovedAtomicTemporary(file: File, target: File): Boolean =
        file.parentFile == target.parentFile &&
            file.name.startsWith(".${target.name}.tmp.") &&
            file.name.endsWith(".tmp")

    private data class ActiveDatabase(
        val location: UserDatabaseLocation,
        val handle: UserDatabaseHandle,
        val session: ManagedUserDatabaseSession,
    )

    companion object {
        fun create(context: Context): UserDatabaseManager {
            val applicationContext = context.applicationContext
            val identity = DeviceIdentityStore.create(applicationContext).getOrCreate()
            val databaseRoot = requireNotNull(applicationContext.getDatabasePath("probe").parentFile)
            val wrappedKeyRoot = File(applicationContext.noBackupFilesDir, "security/database_keys")
            val files = UserDatabaseFiles(databaseRoot, wrappedKeyRoot, identity)
            val keyStore = DatabaseKeyStore(
                files = DatabaseKeyFileStoreFactory { location ->
                    AtomicEncryptedFileStore(location.wrappedKeyDirectory, AndroidAtomicFileOperations)
                },
                crypto = KeystoreAesGcm(AndroidKeystoreKeyProvider()),
                spec = SecurityAliases.DATABASE_KEY,
            )
            return UserDatabaseManager(files, keyStore, RoomUserDatabaseOpener(applicationContext))
        }

        internal fun createForInstrumentation(
            context: Context,
            installationIdentity: String,
            lifecycleObserver: UserDatabaseLifecycleObserver = UserDatabaseLifecycleObserver.NONE,
        ): UserDatabaseInstrumentationRuntime {
            val applicationContext = context.applicationContext
                ?: throw IllegalStateException("INSTRUMENTATION_CONTEXT_REQUIRED")
            return UserDatabaseInstrumentationRuntime.create(
                context = applicationContext,
                installationIdentity = installationIdentity,
                lifecycleObserver = lifecycleObserver,
            )
        }
    }
}

internal class RoomUserDatabaseOpener(
    private val context: Context,
) : ManagedUserDatabaseOpener {
    override suspend fun open(
        location: UserDatabaseLocation,
        factoryPassphrase: ByteArray,
    ): ManagedUserDatabaseSession {
        Logger.setTarget(NoopTarget())
        SqlCipherLoggingPolicy.requireInstalled()
        System.loadLibrary(SQLCIPHER_LIBRARY_NAME)
        val expectedFile = context.getDatabasePath(location.databaseFile.name).canonicalFile
        if (expectedFile != location.databaseFile.canonicalFile) throw IllegalStateException()
        val factoryConstructor: (ByteArray) -> SupportOpenHelperFactory = ::SupportOpenHelperFactory
        var database: UserDatabase? = null
        return try {
            database = Room.databaseBuilder(context, UserDatabase::class.java, location.databaseFile.name)
                .openHelperFactory(factoryConstructor(factoryPassphrase))
                .build()
            database.openHelper.writableDatabase
            RoomUserDatabaseSession(database, factoryPassphrase)
        } catch (_: Throwable) {
            try {
                database?.close()
            } catch (_: Throwable) {
                // Opening remains failed; no database or exception detail is published.
            } finally {
                factoryPassphrase.fill(0)
            }
            throw IllegalStateException("USER_DATABASE_OPEN_FAILED")
        }
    }

    private companion object {
        const val SQLCIPHER_LIBRARY_NAME = "sqlcipher"
    }
}

private class RoomUserDatabaseSession(
    override val database: UserDatabase,
    private val factoryPassphrase: ByteArray,
) : ManagedUserDatabaseSession {
    private var closed = false

    override suspend fun initializePersonalBook() {
        database.withTransaction {
            val books = database.books()
            val existing = books.findByKey(UserDatabaseSchema.PERSONAL_BOOK_KEY)
            val created = existing == null
            if (created) books.insert(BookEntity())
            val personal = books.findAll().filter { it.bookKey == UserDatabaseSchema.PERSONAL_BOOK_KEY }
            check(personal.size == 1) { "PERSONAL_BOOK_INITIALIZATION_FAILED" }
            if (created) check(personal.single() == BookEntity()) { "PERSONAL_BOOK_INITIALIZATION_FAILED" }
        }
    }

    override fun closeDatabase() {
        if (!closed) {
            closed = true
            database.close()
        }
    }

    override fun clearFactoryPassphrase() {
        factoryPassphrase.fill(0)
    }
}

internal class UserDatabaseInstrumentationRuntime private constructor(
    private val context: Context,
    val files: UserDatabaseFiles,
    val crypto: KeystoreAesGcm,
    val spec: com.example.account_book.security.SecurityMaterialSpec,
    val keyStore: DatabaseKeyStore,
    val manager: UserDatabaseManager,
) {
    private val managers = mutableListOf(manager)
    private val specs = mutableListOf(spec)

    fun location(userId: String): UserDatabaseLocation = files.resolve(userId)

    fun newManagerForTest(
        alternateSpec: com.example.account_book.security.SecurityMaterialSpec,
        lifecycleObserver: UserDatabaseLifecycleObserver = UserDatabaseLifecycleObserver.NONE,
    ): UserDatabaseManager {
        SecurityAliases.requireDatabaseKeyPurpose(alternateSpec)
        check(alternateSpec.alias.startsWith(SecurityAliases.TEST_ALIAS_PREFIX))
        val alternateKeyStore = DatabaseKeyStore(keyStoreFactory(), crypto, alternateSpec)
        specs += alternateSpec
        return UserDatabaseManager(
            files = files,
            keys = alternateKeyStore,
            opener = RoomUserDatabaseOpener(context),
            lifecycleObserver = lifecycleObserver,
        ).also(managers::add)
    }

    suspend fun clearInstrumentationResources(userIds: Set<String>) {
        validateTestBoundary()
        managers.asReversed().forEach { it.destroy() }
        val locations = userIds.map(files::resolve)
        locations.forEach(::deleteLocation)
        specs.map { it.alias }.distinct().forEach { alias ->
            check(alias.startsWith(SecurityAliases.TEST_ALIAS_PREFIX))
            crypto.deleteKey(specs.first { it.alias == alias })
        }
        val wrappedRoot = files.wrappedKeyRootForTest()
        if (wrappedRoot.exists()) {
            check(wrappedRoot.listFiles().orEmpty().isEmpty())
            check(wrappedRoot.delete())
        }
    }

    private fun deleteLocation(location: UserDatabaseLocation) {
        val databaseRoot = files.databaseRootForTest()
        val wrappedRoot = files.wrappedKeyRootForTest()
        val database = location.databaseFile.canonicalFile
        val keyDirectory = location.wrappedKeyDirectory.canonicalFile
        check(database.parentFile == databaseRoot)
        check(database.name.startsWith(files.databasePrefixForTest()) && database.name.endsWith(".db"))
        check(keyDirectory.parentFile == wrappedRoot && keyDirectory.name == location.ownerKey)

        listOf(database, File(database.path + "-wal"), File(database.path + "-shm"), File(database.path + "-journal"))
            .forEach(::deleteExact)
        if (keyDirectory.exists()) {
            keyDirectory.listFiles().orEmpty().forEach { child ->
                val approved = child.name == UserDatabaseLocation.WRAPPED_KEY_FILE_NAME ||
                    child.name.startsWith(".${UserDatabaseLocation.WRAPPED_KEY_FILE_NAME}.tmp.")
                check(approved && child.isFile)
                deleteExact(child)
            }
            check(keyDirectory.listFiles().orEmpty().isEmpty())
            check(keyDirectory.delete())
        }
    }

    private fun deleteExact(file: File) {
        if (file.exists()) check(file.isFile && file.delete())
    }

    private fun validateTestBoundary() {
        check(context.packageName == CUTOVER_PACKAGE)
        check(context.applicationInfo.uid == Process.myUid())
        check(files.databasePrefixForTest() == TEST_DATABASE_PREFIX)
        val databaseRoot = requireNotNull(context.getDatabasePath("probe").parentFile).canonicalFile
        check(files.databaseRootForTest() == databaseRoot)
        val noBackupRoot = context.noBackupFilesDir.canonicalFile
        val wrappedRoot = files.wrappedKeyRootForTest()
        check(wrappedRoot.parentFile == noBackupRoot && wrappedRoot.name == TEST_WRAPPED_KEY_DIRECTORY)
        check(spec.alias == SecurityAliases.TEST_ALIAS_PREFIX + TEST_ALIAS_SUFFIX)
    }

    private fun keyStoreFactory(): DatabaseKeyFileStoreFactory = DatabaseKeyFileStoreFactory { location ->
        AtomicEncryptedFileStore(location.wrappedKeyDirectory, AndroidAtomicFileOperations)
    }

    companion object {
        private const val CUTOVER_PACKAGE = "com.example.account_book.cutover"
        const val TEST_DATABASE_PREFIX = "account_book_test_task12_"
        const val TEST_WRAPPED_KEY_DIRECTORY = "account_book_test_task12_keys"
        const val TEST_ALIAS_SUFFIX = "task12_database"

        fun create(
            context: Context,
            installationIdentity: String,
            lifecycleObserver: UserDatabaseLifecycleObserver,
        ): UserDatabaseInstrumentationRuntime {
            check(context.packageName == CUTOVER_PACKAGE)
            check(context.applicationInfo.uid == Process.myUid())
            val databaseRoot = requireNotNull(context.getDatabasePath("probe").parentFile)
            val wrappedRoot = File(context.noBackupFilesDir, TEST_WRAPPED_KEY_DIRECTORY)
            val files = UserDatabaseFiles(
                databaseDirectory = databaseRoot,
                wrappedKeyDirectory = wrappedRoot,
                installationIdentity = installationIdentity,
                databasePrefix = TEST_DATABASE_PREFIX,
            )
            val crypto = KeystoreAesGcm(AndroidKeystoreKeyProvider())
            val spec = SecurityAliases.testSpec(
                com.example.account_book.security.EncryptionPurpose.DATABASE_KEY,
                TEST_ALIAS_SUFFIX,
            )
            val factory = DatabaseKeyFileStoreFactory { location ->
                AtomicEncryptedFileStore(location.wrappedKeyDirectory, AndroidAtomicFileOperations)
            }
            val keyStore = DatabaseKeyStore(factory, crypto, spec)
            val manager = UserDatabaseManager(
                files = files,
                keys = keyStore,
                opener = RoomUserDatabaseOpener(context),
                lifecycleObserver = lifecycleObserver,
            )
            return UserDatabaseInstrumentationRuntime(context, files, crypto, spec, keyStore, manager)
        }
    }
}
