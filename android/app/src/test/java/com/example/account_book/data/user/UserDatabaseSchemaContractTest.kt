package com.example.account_book.data.user

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class UserDatabaseSchemaContractTest {
    @Test
    fun databaseDeclaresOnlyTheApprovedVersionOneSchema() {
        val database = requiredProductionSource("data/user/UserDatabase.kt")
        val schema = requiredProductionSource("data/user/UserDatabaseSchema.kt")

        assertTrue(database.contains("version = UserDatabaseSchema.VERSION"))
        assertTrue(database.contains("exportSchema = true"))
        assertTrue(schema.contains("const val VERSION = 1"))
        assertEquals(
            APPROVED_TABLES,
            Regex("const val [A-Z_]+ = \"([a-z_]+)\"")
                .findAll(schema)
                .map { it.groupValues[1] }
                .filter { it in APPROVED_TABLES }
                .toSet(),
        )

        listOf(
            "Room.databaseBuilder",
            "SupportOpenHelperFactory",
            "fallbackToDestructiveMigration",
            "account_book_db",
        ).forEach { forbidden ->
            assertFalse("UserDatabase exposes a forbidden runtime or legacy entry: $forbidden", database.contains(forbidden))
        }
    }

    @Test
    fun entitiesPreserveIdentityMoneyCategoryAndOutboxContracts() {
        val sources = APPROVED_ENTITIES.associateWith(::requiredEntitySource)
        val allEntities = sources.values.joinToString("\n")

        val book = sources.getValue("BookEntity")
        assertTrue(book.contains("val bookKey: String = UserDatabaseSchema.PERSONAL_BOOK_KEY"))
        listOf("val type: BookType", "val remoteBookId: Long?", "val memberRole: String?", "val currencyCode: String", "lastSuccessfulCategoryCatalogAt").forEach {
            assertTrue("Book shared-reservation or catalog metadata is missing: $it", book.contains(it))
        }
        val schema = requiredProductionSource("data/user/UserDatabaseSchema.kt")
        assertTrue(schema.contains("const val PERSONAL_BOOK_KEY = \"personal\""))
        assertTrue(schema.contains("const val SHARED_BOOK_KEY_PREFIX = \"shared:\""))

        listOf("TransactionEntity", "BudgetEntity", "SyncOperationEntity", "ConflictEntity").forEach { entity ->
            assertTrue("Business or outbox entity lacks bookKey: $entity", sources.getValue(entity).contains("val bookKey: String"))
        }
        val category = sources.getValue("CategoryEntity")
        assertTrue(category.contains("val code: String"))
        assertTrue(category.contains("val isActive: Boolean"))
        assertTrue(category.contains("val lastSeenInCatalogAt: Long"))
        assertFalse("Category belongs to the user database, not a book", category.contains("val bookKey:"))
        assertFalse("Category must not reference books", category.contains("BookEntity::class"))

        val transaction = sources.getValue("TransactionEntity")
        assertTrue(transaction.contains("val localId: UUID"))
        assertTrue(transaction.contains("val remoteId: Long?"))
        assertTrue(transaction.contains("val clientTransactionId: UUID"))
        assertTrue(transaction.contains("val amountCents: Long"))
        assertTrue(transaction.contains("val categoryCode: String"))
        assertTrue(transaction.contains("val serverVersion: Long"))
        assertTrue(transaction.contains("val lastMutationId: UUID?"))

        val budget = sources.getValue("BudgetEntity")
        assertTrue(budget.contains("primaryKeys = [\"bookKey\", \"categoryCode\"]"))
        assertTrue(budget.contains("val limitCents: Long"))
        assertTrue(budget.contains("val spentCents: Long"))

        val outbox = sources.getValue("SyncOperationEntity")
        listOf(
            "val sequence: Long",
            "val operationId: UUID",
            "val entityType:",
            "val entityLocalId: String",
            "val knownRemoteId: Long?",
            "val bookKey: String",
            "val operationType:",
            "val mutationId: UUID",
            "val expectedVersion: Long",
            "val normalizedTargetState: String",
            "val attemptState:",
            "val retryCount: Int",
            "val nextAttemptAt: Long?",
            "val safeErrorCategory: String?",
            "val deleteWasConfirmedSynced: Boolean",
            "val deleteRemoteIdEvidence: Long?",
        ).forEach { required -> assertTrue("Outbox field missing: $required", outbox.contains(required)) }

        assertTrue(sources.getValue("ConflictEntity").contains("val bookKey: String"))
        assertTrue(sources.getValue("ConflictEntity").contains("val operationId: UUID?"))

        assertFalse(Regex("\\b(?:Float|Double)\\b").containsMatchIn(allEntities))
        listOf("password", "token", "refresh", "verificationCode", "privateKey", "passphrase").forEach { forbidden ->
            assertFalse("Authentication secret field leaked into schema: $forbidden", allEntities.contains(forbidden, ignoreCase = true))
        }
    }

    @Test
    fun schemaUsesNonCascadingForeignKeysAndRequiredUniqueness() {
        val sources = APPROVED_ENTITIES.associateWith(::requiredEntitySource)
        val referencingSources = listOf(
            sources.getValue("TransactionEntity"),
            sources.getValue("BudgetEntity"),
            sources.getValue("SyncOperationEntity"),
            sources.getValue("ConflictEntity"),
        ).joinToString("\n")

        assertTrue(referencingSources.contains("ForeignKey.NO_ACTION"))
        assertFalse(referencingSources.contains("ForeignKey.CASCADE"))
        assertTrue(sources.getValue("CategoryEntity").contains("@PrimaryKey"))
        assertFalse(sources.getValue("CategoryEntity").contains("ForeignKey("))
        assertFalse(sources.getValue("CategoryEntity").contains("Index("))
        listOf("TransactionEntity", "BudgetEntity", "SyncOperationEntity").forEach { entity ->
            val source = sources.getValue(entity)
            assertTrue(
                "$entity must reference the user-scoped category code with one column",
                Regex(
                    "entity = CategoryEntity::class,\\s*" +
                        "parentColumns = \\[\\\"code\\\"],\\s*" +
                        "childColumns = \\[\\\"categoryCode\\\"]",
                ).containsMatchIn(source),
            )
            assertFalse(
                "$entity must not scope Category by bookKey",
                source.contains("parentColumns = [\"code\", \"bookKey\"]") ||
                    source.contains("childColumns = [\"categoryCode\", \"bookKey\"]"),
            )
        }
        assertTrue(sources.getValue("SyncOperationEntity").contains("value = [\"sequence\"], unique = true"))
    }

    @Test
    fun categoryDaoExposesOnlyTheUserDirectoryWithoutPhysicalCleanup() {
        val dao = requiredProductionSource("data/user/dao/CategoryDao.kt")

        assertTrue(dao.contains("suspend fun findByCode(code: String): CategoryEntity?"))
        assertTrue(dao.contains("suspend fun findAll(): List<CategoryEntity>"))
        assertTrue(dao.contains("suspend fun findActive(): List<CategoryEntity>"))
        assertTrue(dao.contains("WHERE isActive = 1"))
        assertFalse("Category DAO must not query a user directory by book", dao.contains("bookKey"))
        assertFalse("Inactive categories are retained for history", dao.contains("DELETE FROM categories"))
        assertFalse("Production DAO must not expose physical Category deletion", dao.contains("deleteByCode"))
    }

    @Test
    fun sharedBookSupportRemainsSchemaOnly() {
        val userDataSources = File(mainPackageRoot(), "data/user")
            .walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .joinToString("\n") { it.readText() }

        listOf(
            "SharedMemberEntity",
            "SharedPermission",
            "SharedBookApi",
            "SharedBookRepository",
            "SharedBookScreen",
        ).forEach { forbidden ->
            assertFalse("Task 11 must reserve schema only, not implement $forbidden", userDataSources.contains(forbidden))
        }
    }

    @Test
    fun schemaExportIsTrackedAndMaintenanceEntryCannotOpenTheNewDatabase() {
        val schemaExport = File(androidRoot(), "app/schemas/com.example.account_book.data.user.UserDatabase/1.json")
        assertTrue("Room version 1 schema export is missing", schemaExport.isFile)

        val gradle = File(androidRoot(), "app/build.gradle.kts").readText()
        assertTrue(gradle.contains("room.schemaLocation"))

        val mainActivity = requiredProductionSource("MainActivity.kt")
        val maintenance = requiredProductionSource("ui/maintenance/MaintenanceScreen.kt")
        listOf("UserDatabase", "Room.databaseBuilder", "SupportOpenHelperFactory").forEach { forbidden ->
            assertFalse("Normal maintenance entry references the new database: $forbidden", mainActivity.contains(forbidden))
            assertFalse("Maintenance screen references the new database: $forbidden", maintenance.contains(forbidden))
        }
    }

    private fun requiredEntitySource(simpleName: String): String =
        requiredProductionSource("data/user/entity/$simpleName.kt")

    private fun requiredProductionSource(relativeToPackage: String): String {
        val file = File(mainPackageRoot(), relativeToPackage)
        assertTrue("Required Task 11 source is missing: ${file.invariantSeparatorsPath}", file.isFile)
        return file.readText()
    }

    private fun mainPackageRoot(): File = File(androidRoot(), "app/src/main/java/com/example/account_book")

    private fun androidRoot(): File =
        generateSequence(File(System.getProperty("user.dir")).canonicalFile) { it.parentFile }
            .first { File(it, "app/src/main").isDirectory }

    companion object {
        private val APPROVED_TABLES = setOf(
            "books",
            "categories",
            "transactions",
            "budgets",
            "sync_operations",
            "conflicts",
        )
        private val APPROVED_ENTITIES = setOf(
            "BookEntity",
            "CategoryEntity",
            "TransactionEntity",
            "BudgetEntity",
            "SyncOperationEntity",
            "ConflictEntity",
        )
    }
}
