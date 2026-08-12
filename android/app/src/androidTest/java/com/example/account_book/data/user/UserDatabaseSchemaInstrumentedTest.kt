package com.example.account_book.data.user

import android.content.Context
import android.os.ParcelFileDescriptor
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.account_book.SqlCipherLoggingPolicy
import com.example.account_book.data.user.entity.BookEntity
import com.example.account_book.data.user.entity.BudgetEntity
import com.example.account_book.data.user.entity.CategoryEntity
import com.example.account_book.data.user.entity.ConflictEntity
import com.example.account_book.data.user.entity.SyncOperationEntity
import com.example.account_book.data.user.entity.TransactionEntity
import com.example.account_book.security.AndroidAtomicFileOperations
import com.example.account_book.security.AndroidKeystoreKeyProvider
import com.example.account_book.security.AtomicEncryptedFileStore
import com.example.account_book.security.EncryptionPurpose
import com.example.account_book.security.KeystoreAesGcm
import com.example.account_book.security.SecurityAliases
import com.example.account_book.security.StoreFile
import kotlinx.coroutines.runBlocking
import net.zetetic.database.Logger
import net.zetetic.database.NoopTarget
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileInputStream
import java.io.RandomAccessFile
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class UserDatabaseSchemaInstrumentedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private val secureRandom = SecureRandom()
    private val testRoot: File by lazy { File(context.noBackupFilesDir, TEST_DIRECTORY) }
    private val databaseSpec = SecurityAliases.testSpec(EncryptionPurpose.DATABASE_KEY, TEST_ALIAS_SUFFIX)
    private val databaseNames = mutableListOf<String>()

    @Before
    fun provePreviousRunLeftNoTask11Resources() {
        Logger.setTarget(NoopTarget())
        SqlCipherLoggingPolicy.requireInstalled()
        assertTrue(testRoot.canonicalPath.startsWith(context.noBackupFilesDir.canonicalPath + File.separator))
        assertFalse("A prior Task 11 wrapped key or temporary file remains", testRoot.exists())
        assertEquals(emptyList<String>(), task11AliasesInKeystore())
        assertEquals(emptyList<String>(), task11DatabaseResources())
        drainShellCommand("logcat -c")
    }

    @After
    fun removeOnlyTask11Resources() {
        databaseNames.forEach(::deleteTaskDatabase)
        databaseNames.clear()
        AndroidKeystoreKeyProvider().delete(databaseSpec.alias)
        if (testRoot.exists() && !testRoot.deleteRecursively()) {
            fail("Unable to delete Task 11 test storage")
        }
        assertEquals(emptyList<String>(), task11AliasesInKeystore())
        assertEquals(emptyList<String>(), task11DatabaseResources())
        assertFalse(testRoot.exists())
    }

    @Test
    fun encryptedVersionOneSchemaEnforcesIdentityReferencesSequenceAndSafeFailures() = runBlocking {
        Logger.setTarget(NoopTarget())
        SqlCipherLoggingPolicy.requireInstalled()
        System.loadLibrary("sqlcipher")

        val primaryName = newDatabaseName("primary")
        val corruptName = newDatabaseName("corrupt")
        val primaryFile = context.getDatabasePath(primaryName)
        val corruptFile = context.getDatabasePath(corruptName)
        val crypto = KeystoreAesGcm(AndroidKeystoreKeyProvider())
        val files = AtomicEncryptedFileStore(testRoot, AndroidAtomicFileOperations)
        val generatedKey = ByteArray(DATABASE_KEY_BYTES).also(secureRandom::nextBytes)
        val businessMarker = "task11-business-${UUID.randomUUID()}"
        val categoryCode = "expense.task11_${UUID.randomUUID().toString().replace("-", "")}"
        val inactiveCategoryCode = "expense.task11_inactive_${UUID.randomUUID().toString().replace("-", "")}"
        val transactionOnlyCategoryCode = "expense.task11_transaction_${UUID.randomUUID().toString().replace("-", "")}"
        val budgetOnlyCategoryCode = "expense.task11_budget_${UUID.randomUUID().toString().replace("-", "")}"
        val outboxOnlyCategoryCode = "expense.task11_outbox_${UUID.randomUUID().toString().replace("-", "")}"
        val sharedBookKey = "${UserDatabaseSchema.SHARED_BOOK_KEY_PREFIX}task11_${UUID.randomUUID()}"
        val transactionLocalId = UUID.randomUUID()
        val clientTransactionId = UUID.randomUUID()
        val firstOperationId = UUID.randomUUID()

        try {
            files.write(StoreFile.DATABASE_KEY_MATERIAL, crypto.encrypt(databaseSpec, generatedKey))
            generatedKey.fill(0)

            withWrappedDatabase(primaryName, files, crypto) { database ->
                assertRuntimeSchema(database)
                database.books().insert(BookEntity())
                database.books().insert(
                    BookEntity(
                        bookKey = sharedBookKey,
                        type = BookType.SHARED,
                        remoteBookId = 101L,
                    ),
                )
                database.categories().insert(category(categoryCode, businessMarker))
                database.categories().insert(category(inactiveCategoryCode, "inactive", isActive = false))
                database.categories().insert(category(transactionOnlyCategoryCode, "transaction-only"))
                database.categories().insert(category(budgetOnlyCategoryCode, "budget-only"))
                database.categories().insert(category(outboxOnlyCategoryCode, "outbox-only"))

                assertEquals(5, database.categories().findAll().size)
                assertEquals(
                    setOf(categoryCode, transactionOnlyCategoryCode, budgetOnlyCategoryCode, outboxOnlyCategoryCode),
                    database.categories().findActive().map { it.code }.toSet(),
                )
                assertFalse(requireNotNull(database.categories().findByCode(inactiveCategoryCode)).isActive)

                val transaction = TransactionEntity(
                    localId = transactionLocalId,
                    remoteId = null,
                    clientTransactionId = clientTransactionId,
                    amountCents = 12_345L,
                    categoryCode = categoryCode,
                    type = CategoryType.EXPENSE,
                    remark = businessMarker,
                    merchant = null,
                    occurredAt = 2_000L,
                    createdAt = null,
                    serverVersion = 0L,
                    lastMutationId = UUID.randomUUID(),
                    syncState = UserSyncState.PENDING_CREATE,
                )
                database.transactions().insert(transaction)
                val sharedTransaction = transaction.copy(
                    localId = UUID.randomUUID(),
                    bookKey = sharedBookKey,
                    clientTransactionId = UUID.randomUUID(),
                    remark = null,
                )
                database.transactions().insert(sharedTransaction)
                database.transactions().insert(
                    transaction.copy(
                        localId = UUID.randomUUID(),
                        clientTransactionId = UUID.randomUUID(),
                        categoryCode = transactionOnlyCategoryCode,
                        remark = null,
                    ),
                )
                val budget = BudgetEntity(
                    categoryCode = categoryCode,
                    limitCents = 50_000L,
                    spentCents = 12_345L,
                    serverVersion = 1L,
                    lastMutationId = UUID.randomUUID(),
                    syncState = UserSyncState.PENDING_UPDATE,
                )
                database.budgets().insert(budget)
                database.budgets().insert(
                    budget.copy(
                        bookKey = sharedBookKey,
                        limitCents = 60_000L,
                    ),
                )
                database.budgets().insert(
                    budget.copy(
                        categoryCode = budgetOnlyCategoryCode,
                        limitCents = 70_000L,
                    ),
                )

                val firstSequence = database.syncOperations().insert(
                    operation(
                        operationId = firstOperationId,
                        entityLocalId = transactionLocalId.toString(),
                        categoryCode = categoryCode,
                        normalizedTargetState = businessMarker,
                    ),
                )
                val deletedSequence = database.syncOperations().insert(
                    operation(
                        operationId = UUID.randomUUID(),
                        entityLocalId = UUID.randomUUID().toString(),
                        categoryCode = categoryCode,
                        normalizedTargetState = "{}",
                        operationType = SyncOperationType.DELETE,
                        knownRemoteId = 77L,
                        deleteWasConfirmedSynced = true,
                        deleteRemoteIdEvidence = 77L,
                    ),
                )
                val deletedOperation = database.syncOperations().findByBook(UserDatabaseSchema.PERSONAL_BOOK_KEY).last()
                assertTrue(deletedOperation.deleteWasConfirmedSynced)
                assertEquals(77L, deletedOperation.deleteRemoteIdEvidence)
                database.syncOperations().deleteByOperationId(deletedOperation.operationId)
                val replacementSequence = database.syncOperations().insert(
                    operation(
                        operationId = UUID.randomUUID(),
                        entityLocalId = UUID.randomUUID().toString(),
                        categoryCode = categoryCode,
                        normalizedTargetState = "{}",
                    ),
                )
                database.syncOperations().insert(
                    operation(
                        operationId = UUID.randomUUID(),
                        entityLocalId = sharedTransaction.localId.toString(),
                        categoryCode = categoryCode,
                        normalizedTargetState = "{}",
                        bookKey = sharedBookKey,
                    ),
                )
                database.syncOperations().insert(
                    operation(
                        operationId = UUID.randomUUID(),
                        entityLocalId = UUID.randomUUID().toString(),
                        categoryCode = outboxOnlyCategoryCode,
                        normalizedTargetState = "{}",
                    ),
                )

                assertTrue(firstSequence > 0)
                assertTrue(deletedSequence > firstSequence)
                assertTrue(replacementSequence > deletedSequence)
                assertEquals(transaction, database.transactions().findByLocalId(transactionLocalId))
                assertNull(database.transactions().findByLocalId(transactionLocalId)?.remoteId)
                assertEquals(12_345L, database.budgets().find(UserDatabaseSchema.PERSONAL_BOOK_KEY, categoryCode)?.spentCents)
                assertEquals(categoryCode, database.transactions().findByBook(sharedBookKey).single().categoryCode)
                assertEquals(categoryCode, database.budgets().findByBook(sharedBookKey).single().categoryCode)
                assertEquals(categoryCode, database.syncOperations().findByBook(sharedBookKey).single().categoryCode)

                database.conflicts().insert(
                    ConflictEntity(
                        conflictId = UUID.randomUUID(),
                        entityType = SyncEntityType.TRANSACTION,
                        entityLocalId = transactionLocalId.toString(),
                        operationId = firstOperationId,
                        conflictType = ConflictType.VERSION_CONFLICT,
                        localState = businessMarker,
                        remoteState = null,
                        serverVersion = 2L,
                        resolutionStatus = ConflictResolutionStatus.UNRESOLVED,
                        createdAt = 3_000L,
                        updatedAt = 3_000L,
                    ),
                )
                assertEquals(1, database.conflicts().findByBook(UserDatabaseSchema.PERSONAL_BOOK_KEY).size)

                listOf(categoryCode, transactionOnlyCategoryCode, budgetOnlyCategoryCode, outboxOnlyCategoryCode).forEach { referencedCode ->
                    assertNotNull(captureFailure {
                        database.openHelper.writableDatabase.execSQL(
                            "DELETE FROM categories WHERE code = ?",
                            arrayOf(referencedCode),
                        )
                    })
                    assertNotNull(database.categories().findByCode(referencedCode))
                }
                assertNotNull(captureFailure {
                    database.categories().insert(
                        category(categoryCode, "duplicate", isActive = false),
                    )
                })
                assertNotNull(captureFailure {
                    database.transactions().insert(
                        transaction.copy(localId = UUID.randomUUID(), remoteId = 88L),
                    )
                })
                assertNotNull(captureFailure { database.budgets().insert(budget.copy(limitCents = 60_000L)) })
            }

            assertTrue(primaryFile.isFile)
            assertFalse(readHeader(primaryFile).contentEquals(SQLITE_PLAINTEXT_HEADER))

            withWrappedDatabase(primaryName, files, crypto) { database ->
                assertEquals(businessMarker, database.transactions().findByLocalId(transactionLocalId)?.remark)
                assertEquals(clientTransactionId, database.transactions().findByLocalId(transactionLocalId)?.clientTransactionId)
            }

            val primaryHash = sha256(primaryFile)
            val wrongKey = ByteArray(DATABASE_KEY_BYTES).also(secureRandom::nextBytes)
            val wrongKeyFailure = captureOpenFailure {
                withFactoryKey(primaryName, wrongKey) { database -> database.openHelper.writableDatabase }
            }
            assertNotNull(wrongKeyFailure)
            assertArrayEquals(primaryHash, sha256(primaryFile))

            primaryFile.copyTo(corruptFile, overwrite = true)
            RandomAccessFile(corruptFile, "rw").use { file ->
                file.seek(64)
                file.write(ByteArray(64).also(secureRandom::nextBytes))
            }
            val corruptHash = sha256(corruptFile)
            val corruptKey = unwrapDatabaseKey(files, crypto)
            val corruptFailure = captureOpenFailure {
                withFactoryKey(corruptName, corruptKey) { database -> database.openHelper.writableDatabase }
            }
            assertNotNull(corruptFailure)
            assertArrayEquals(corruptHash, sha256(corruptFile))

            assertTrue(files.exists(StoreFile.DATABASE_KEY_MATERIAL))
            assertTrue(testRoot.listFiles().orEmpty().none { it.name.contains(".tmp.") })
            val logcat = drainShellCommand("logcat -d -v threadtime")
            listOf(
                businessMarker,
                categoryCode,
                inactiveCategoryCode,
                transactionOnlyCategoryCode,
                budgetOnlyCategoryCode,
                outboxOnlyCategoryCode,
                sharedBookKey,
                transactionLocalId.toString(),
                clientTransactionId.toString(),
                firstOperationId.toString(),
                primaryName,
                corruptName,
                primaryFile.absolutePath,
                corruptFile.absolutePath,
                testRoot.absolutePath,
                databaseSpec.alias,
            ).forEach { forbidden ->
                assertFalse("Logcat leaked a Task 11 controlled value", logcat.contains(forbidden))
            }
        } finally {
            generatedKey.fill(0)
        }
    }

    private suspend fun assertRuntimeSchema(database: UserDatabase) {
        val tableNames = database.openHelper.readableDatabase.query(
            "SELECT name FROM sqlite_master WHERE type = 'table' AND name IN " +
                "('books','categories','transactions','budgets','sync_operations','conflicts') ORDER BY name",
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) add(cursor.getString(0))
            }
        }
        assertEquals(
            listOf("books", "budgets", "categories", "conflicts", "sync_operations", "transactions"),
            tableNames,
        )
        assertEquals(UserDatabaseSchema.VERSION, database.openHelper.readableDatabase.version)
        assertEquals(
            setOf("code", "name", "type", "icon", "isActive", "lastSeenInCatalogAt"),
            tableColumns(database, UserDatabaseSchema.CATEGORIES),
        )
        assertEquals(emptySet<String>(), foreignKeyColumns(database, UserDatabaseSchema.CATEGORIES))
        val expectedBookAndCategoryForeignKeys = setOf(
            "books:bookKey->bookKey:NO ACTION",
            "categories:categoryCode->code:NO ACTION",
        )
        assertEquals(expectedBookAndCategoryForeignKeys, foreignKeyColumns(database, UserDatabaseSchema.TRANSACTIONS))
        assertEquals(expectedBookAndCategoryForeignKeys, foreignKeyColumns(database, UserDatabaseSchema.BUDGETS))
        assertEquals(expectedBookAndCategoryForeignKeys, foreignKeyColumns(database, UserDatabaseSchema.SYNC_OPERATIONS))
        assertEquals(2, foreignKeyCount(database, UserDatabaseSchema.TRANSACTIONS))
        assertEquals(2, foreignKeyCount(database, UserDatabaseSchema.BUDGETS))
        assertEquals(2, foreignKeyCount(database, UserDatabaseSchema.SYNC_OPERATIONS))
        assertEquals(2, foreignKeyCount(database, UserDatabaseSchema.CONFLICTS))
    }

    private fun tableColumns(database: UserDatabase, table: String): Set<String> =
        database.openHelper.readableDatabase.query("PRAGMA table_info(`$table`)").use { cursor ->
            buildSet {
                while (cursor.moveToNext()) add(cursor.getString(cursor.getColumnIndexOrThrow("name")))
            }
        }

    private fun foreignKeyColumns(database: UserDatabase, table: String): Set<String> =
        database.openHelper.readableDatabase.query("PRAGMA foreign_key_list(`$table`)").use { cursor ->
            buildSet {
                while (cursor.moveToNext()) {
                    val referenceTable = cursor.getString(cursor.getColumnIndexOrThrow("table"))
                    val from = cursor.getString(cursor.getColumnIndexOrThrow("from"))
                    val to = cursor.getString(cursor.getColumnIndexOrThrow("to"))
                    val onDelete = cursor.getString(cursor.getColumnIndexOrThrow("on_delete"))
                    add("$referenceTable:$from->$to:$onDelete")
                }
            }
        }

    private fun foreignKeyCount(database: UserDatabase, table: String): Int =
        database.openHelper.readableDatabase.query("PRAGMA foreign_key_list(`$table`)").use { cursor ->
            val constraintIds = mutableSetOf<Int>()
            while (cursor.moveToNext()) {
                assertEquals("NO ACTION", cursor.getString(cursor.getColumnIndexOrThrow("on_delete")))
                constraintIds += cursor.getInt(cursor.getColumnIndexOrThrow("id"))
            }
            constraintIds.size
        }

    private fun operation(
        operationId: UUID,
        entityLocalId: String,
        categoryCode: String,
        normalizedTargetState: String,
        bookKey: String = UserDatabaseSchema.PERSONAL_BOOK_KEY,
        operationType: SyncOperationType = SyncOperationType.CREATE,
        knownRemoteId: Long? = null,
        deleteWasConfirmedSynced: Boolean = false,
        deleteRemoteIdEvidence: Long? = null,
    ): SyncOperationEntity = SyncOperationEntity(
        operationId = operationId,
        entityType = SyncEntityType.TRANSACTION,
        entityLocalId = entityLocalId,
        knownRemoteId = knownRemoteId,
        bookKey = bookKey,
        categoryCode = categoryCode,
        operationType = operationType,
        mutationId = UUID.randomUUID(),
        expectedVersion = 0L,
        normalizedTargetState = normalizedTargetState,
        attemptState = SyncAttemptState.NEVER_ATTEMPTED,
        status = SyncOperationStatus.PENDING,
        retryCount = 0,
        nextAttemptAt = null,
        lastErrorCategory = null,
        safeErrorCategory = null,
        deleteWasConfirmedSynced = deleteWasConfirmedSynced,
        deleteRemoteIdEvidence = deleteRemoteIdEvidence,
    )

    private fun category(
        code: String,
        name: String,
        isActive: Boolean = true,
    ): CategoryEntity = CategoryEntity(
        code = code,
        name = name,
        type = CategoryType.EXPENSE,
        icon = "task11_icon",
        isActive = isActive,
        lastSeenInCatalogAt = 1_000L,
    )

    private suspend fun <T> withWrappedDatabase(
        name: String,
        files: AtomicEncryptedFileStore,
        crypto: KeystoreAesGcm,
        block: suspend (UserDatabase) -> T,
    ): T = withFactoryKey(name, unwrapDatabaseKey(files, crypto), block)

    private fun unwrapDatabaseKey(
        files: AtomicEncryptedFileStore,
        crypto: KeystoreAesGcm,
    ): ByteArray = crypto.decrypt(databaseSpec, requireNotNull(files.read(StoreFile.DATABASE_KEY_MATERIAL)))

    private suspend fun <T> withFactoryKey(
        name: String,
        unwrappedKey: ByteArray,
        block: suspend (UserDatabase) -> T,
    ): T {
        val factoryPassphrase = unwrappedKey.copyOf()
        unwrappedKey.fill(0)
        var database: UserDatabase? = null
        return try {
            database = Room.databaseBuilder(context, UserDatabase::class.java, name)
                .openHelperFactory(SupportOpenHelperFactory(factoryPassphrase))
                .build()
            block(database)
        } finally {
            database?.close()
            factoryPassphrase.fill(0)
        }
    }

    private fun newDatabaseName(role: String): String =
        "account_book_test_task11_${role}_${UUID.randomUUID().toString().replace("-", "")}.db".also { name ->
            check(name != "account_book_db")
            databaseNames += name
            deleteTaskDatabase(name)
        }

    private fun deleteTaskDatabase(name: String) {
        check(name.startsWith(DATABASE_PREFIX) && name.endsWith(".db"))
        context.deleteDatabase(name)
        val databaseFile = context.getDatabasePath(name)
        listOf(
            databaseFile,
            File(databaseFile.path + "-wal"),
            File(databaseFile.path + "-shm"),
            File(databaseFile.path + "-journal"),
        ).forEach { file ->
            if (file.exists() && !file.delete()) fail("Unable to delete Task 11 database resource")
        }
    }

    private fun task11DatabaseResources(): List<String> =
        context.getDatabasePath("placeholder").parentFile.orEmptyDirectory()
            .filter { it.name.startsWith(DATABASE_PREFIX) }
            .map(File::getName)
            .sorted()

    private fun File?.orEmptyDirectory(): List<File> = this?.listFiles()?.toList().orEmpty()

    private fun task11AliasesInKeystore(): List<String> {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return keyStore.aliases().toList().filter { it == databaseSpec.alias }.sorted()
    }

    private suspend fun captureOpenFailure(block: suspend () -> Unit): Throwable? = try {
        block()
        null
    } catch (failure: Throwable) {
        failure
    }

    private suspend fun captureFailure(block: suspend () -> Unit): Throwable? = try {
        block()
        null
    } catch (failure: Throwable) {
        failure
    }

    private fun readHeader(file: File): ByteArray =
        FileInputStream(file).use { input ->
            ByteArray(SQLITE_PLAINTEXT_HEADER.size).also { header ->
                assertEquals(header.size, input.read(header))
            }
        }

    private fun sha256(file: File): ByteArray = MessageDigest.getInstance("SHA-256").digest(file.readBytes())

    private fun drainShellCommand(command: String): String {
        val descriptor: ParcelFileDescriptor = instrumentation.uiAutomation.executeShellCommand(command)
        return ParcelFileDescriptor.AutoCloseInputStream(descriptor).bufferedReader().use { it.readText() }
    }

    companion object {
        private const val DATABASE_KEY_BYTES = 32
        private const val DATABASE_PREFIX = "account_book_test_task11_"
        private const val TEST_DIRECTORY = "account_book_test_task11_schema"
        private const val TEST_ALIAS_SUFFIX = "task11_schema"
        private val SQLITE_PLAINTEXT_HEADER = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)
    }
}
