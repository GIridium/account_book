package com.example.app.migration

import com.example.app.support.PostgresIntegrationTest
import org.flywaydb.core.api.FlywayException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.core.env.Environment
import java.security.MessageDigest
import java.sql.Connection
import java.sql.SQLException
import java.util.UUID
import javax.sql.DataSource

@PostgresIntegrationTest
class AndroidSyncV5MigrationTest {

    @Autowired
    private lateinit var dataSource: DataSource

    @Autowired
    private lateinit var environment: Environment

    @Test
    fun `protected migration checksum normalizes only UTF-8 CRLF bytes`() {
        val lf = "alpha\nbeta\n".toByteArray(Charsets.UTF_8)
        val crlf = "alpha\r\nbeta\r\n".toByteArray(Charsets.UTF_8)
        val baseline = protectedMigrationSha256(lf)

        assertEquals(baseline, protectedMigrationSha256(crlf))
        assertNotEquals(baseline, protectedMigrationSha256("alpha\nBeta\n".toByteArray(Charsets.UTF_8)))
        assertNotEquals(
            baseline,
            protectedMigrationSha256(
                byteArrayOf(0xef.toByte(), 0xbb.toByte(), 0xbf.toByte()) + lf,
            ),
        )
        assertNotEquals(baseline, protectedMigrationSha256("alpha\rbeta\n".toByteArray(Charsets.UTF_8)))
        assertNotEquals(baseline, protectedMigrationSha256(lf + "tail".toByteArray(Charsets.UTF_8)))
    }

    @Test
    fun `empty schema migrates through V5 with the complete sync contract`() = withSchema { context ->
        context.flyway().migrate()

        assertEquals("5", context.flyway().info().current().version.toString())
        context.withConnection { connection ->
            assertEquals(5, count(connection, "flyway_schema_history", "success"))
            assertEquals(
                5,
                count(
                    connection,
                    "flyway_schema_history",
                    "success AND version IN ('1', '2', '3', '4', '5')",
                ),
            )
            assertEquals(16, count(connection, "categories", "code IS NOT NULL"))
            assertEquals(16, count(connection, "categories", "code LIKE 'expense.%' OR code LIKE 'income.%'"))
            assertColumn(connection, "categories", "code", nullable = false, type = "character varying")
            assertColumn(connection, "bills", "client_transaction_id", nullable = false, type = "uuid")
            assertColumn(connection, "bills", "book_key", nullable = false, type = "character varying")
            assertColumn(connection, "bills", "version", nullable = false, type = "bigint")
            assertColumn(connection, "bills", "last_mutation_id", nullable = false, type = "uuid")
            assertColumn(connection, "budgets", "book_key", nullable = false, type = "character varying")
            assertColumn(connection, "budgets", "client_transaction_id", nullable = false, type = "uuid")
            assertColumn(connection, "budgets", "category_code", nullable = false, type = "character varying")
            assertColumn(connection, "budgets", "version", nullable = false, type = "bigint")
            assertColumn(connection, "budgets", "last_mutation_id", nullable = false, type = "uuid")
            assertTrue(hasUniqueConstraint(connection, context.schema, "bills", listOf("user_id", "client_transaction_id")))
            assertTrue(hasUniqueConstraint(connection, context.schema, "budgets", listOf("user_id", "category_code")))
            assertTrue(
                hasUniqueConstraint(
                    connection,
                    context.schema,
                    "budgets",
                    listOf("user_id", "client_transaction_id"),
                )
            )
            assertTrue(hasCheckConstraint(connection, context.schema, "bills", "version > 0"))
            assertTrue(hasCheckConstraint(connection, context.schema, "budgets", "version > 0"))
        }
        assertProtectedMigrationChecksums()
    }

    @Test
    fun `V4 history upgrades with deterministic isolated UUID namespaces and stable category codes`() =
        withSchema { context ->
            val fixture = context.installValidV4Fixture()

            context.flyway().migrate()

            assertEquals("5", context.flyway().info().current().version.toString())
            context.withConnection { connection ->
                val billRows = connection.prepareStatement(
                    """
                    SELECT id, client_transaction_id, last_mutation_id, book_key, version
                    FROM bills
                    WHERE user_id = ?
                    ORDER BY id
                    """.trimIndent()
                ).use { statement ->
                    statement.setLong(1, fixture.userId)
                    statement.executeQuery().use { result ->
                        buildList {
                            while (result.next()) {
                                add(
                                    BillSyncRow(
                                        id = result.getLong("id"),
                                        clientTransactionId = result.getObject("client_transaction_id", UUID::class.java),
                                        lastMutationId = result.getObject("last_mutation_id", UUID::class.java),
                                        bookKey = result.getString("book_key"),
                                        version = result.getLong("version"),
                                    )
                                )
                            }
                        }
                    }
                }
                assertEquals(2, billRows.size)
                billRows.forEach { row ->
                    assertNotNull(row.clientTransactionId)
                    assertNotNull(row.lastMutationId)
                    assertNotEquals(row.clientTransactionId, row.lastMutationId)
                    assertEquals("personal", row.bookKey)
                    assertEquals(1L, row.version)
                }
                assertEquals(2, billRows.map { it.clientTransactionId }.toSet().size)
                assertEquals(2, billRows.map { it.lastMutationId }.toSet().size)
                assertEquals(
                    4,
                    (billRows.map { it.clientTransactionId } + billRows.map { it.lastMutationId })
                        .toSet()
                        .size,
                )
                assertTrue(
                    billRows.flatMap { listOf(it.clientTransactionId, it.lastMutationId) }
                        .all { it.version() == SYNTHETIC_UUID_VERSION }
                )

                val budgetRows = connection.prepareStatement(
                    """
                    SELECT id, client_transaction_id, category_code, last_mutation_id, book_key, version
                    FROM budgets
                    WHERE user_id = ?
                    ORDER BY id
                    """.trimIndent()
                ).use { statement ->
                    statement.setLong(1, fixture.userId)
                    statement.executeQuery().use { result ->
                        buildList {
                            while (result.next()) {
                                add(
                                    BudgetSyncRow(
                                        id = result.getLong("id"),
                                        clientTransactionId = result.getObject(
                                            "client_transaction_id",
                                            UUID::class.java,
                                        ),
                                        categoryCode = result.getString("category_code"),
                                        lastMutationId = result.getObject(
                                            "last_mutation_id",
                                            UUID::class.java,
                                        ),
                                        bookKey = result.getString("book_key"),
                                        version = result.getLong("version"),
                                    )
                                )
                            }
                        }
                    }
                }
                assertEquals(2, budgetRows.size)
                assertEquals(setOf("expense.food", "expense.transport"), budgetRows.map { it.categoryCode }.toSet())
                budgetRows.forEach { row ->
                    assertNotNull(row.clientTransactionId)
                    assertNotNull(row.lastMutationId)
                    assertNotEquals(row.clientTransactionId, row.lastMutationId)
                    assertEquals("personal", row.bookKey)
                    assertEquals(1L, row.version)
                }
                assertEquals(2, budgetRows.map { it.clientTransactionId }.toSet().size)
                assertEquals(2, budgetRows.map { it.lastMutationId }.toSet().size)
                val allSyntheticIds =
                    billRows.flatMap { listOf(it.clientTransactionId, it.lastMutationId) } +
                        budgetRows.flatMap { listOf(it.clientTransactionId, it.lastMutationId) }
                assertEquals(8, allSyntheticIds.toSet().size)
                assertTrue(allSyntheticIds.all { it.version() == SYNTHETIC_UUID_VERSION })
                assertEquals(
                    "expense.food",
                    singleString(connection, "SELECT code FROM categories WHERE id = ${fixture.systemCategoryId}")
                )
                assertTrue(
                    singleString(connection, "SELECT code FROM categories WHERE id = ${fixture.userCategoryId}")
                        .matches(Regex("""user\.[0-9a-f-]{36}"""))
                )
            }
        }

    @Test
    fun `same V4 fixture produces stable synthetic identifiers across independent schemas`() {
        val first = captureSyntheticIds()
        val second = captureSyntheticIds()

        assertEquals(first, second)
    }

    @Test
    fun `duplicate V5 business identifiers are rejected by database constraints`() = withSchema { context ->
        val fixture = context.installValidV4Fixture()
        context.flyway().migrate()

        context.withConnection { connection ->
            val clientId = singleUuid(
                connection,
                "SELECT client_transaction_id FROM bills WHERE id = ${fixture.billIds.first()}"
            )
            assertThrows(SQLException::class.java) {
                connection.prepareStatement(
                    """
                    INSERT INTO bills (
                        amount, category_id, bill_date, user_id, client_transaction_id,
                        book_key, version, last_mutation_id
                    )
                    VALUES (1.00, ?, CURRENT_DATE, ?, ?, 'personal', 1, ?)
                    """.trimIndent()
                ).use { statement ->
                    statement.setLong(1, fixture.systemCategoryId)
                    statement.setLong(2, fixture.userId)
                    statement.setObject(3, clientId)
                    statement.setObject(4, UUID.randomUUID())
                    statement.executeUpdate()
                }
            }
            assertThrows(SQLException::class.java) {
                connection.prepareStatement(
                    """
                    INSERT INTO budgets (
                        category_name, category_code, limit_amount, user_id,
                        book_key, version, last_mutation_id
                    )
                    VALUES ('餐饮', 'expense.food', 200.00, ?, 'personal', 1, ?)
                    """.trimIndent()
                ).use { statement ->
                    statement.setLong(1, fixture.userId)
                    statement.setObject(2, UUID.randomUUID())
                    statement.executeUpdate()
                }
            }
        }
    }

    @Test
    fun `unmappable historical budget makes V5 fail atomically without partial structure`() =
        withSchema { context ->
            context.installV4Fixture("无法映射的历史分类")

            assertThrows(FlywayException::class.java) {
                context.flyway().migrate()
            }

            context.withConnection { connection ->
                assertFalse(columnExists(connection, "categories", "code"))
                assertFalse(columnExists(connection, "bills", "client_transaction_id"))
                assertFalse(columnExists(connection, "budgets", "category_code"))
                assertEquals(4, count(connection, "flyway_schema_history", "success"))
                assertEquals(0, count(connection, "flyway_schema_history", "version = '5' AND success"))
            }
            assertProtectedMigrationChecksums()
        }

    private fun captureSyntheticIds(): SyntheticIds {
        lateinit var captured: SyntheticIds
        withSchema { context ->
            val fixture = context.installValidV4Fixture()
            context.flyway().migrate()
            captured = context.withConnection { connection ->
                SyntheticIds(
                    billClientIds = fixture.billIds.map { id ->
                        singleUuid(connection, "SELECT client_transaction_id FROM bills WHERE id = $id")
                    },
                    billMutationIds = fixture.billIds.map { id ->
                        singleUuid(connection, "SELECT last_mutation_id FROM bills WHERE id = $id")
                    },
                    budgetMutationIds = fixture.budgetIds.map { id ->
                        singleUuid(connection, "SELECT last_mutation_id FROM budgets WHERE id = $id")
                    },
                    budgetClientIds = fixture.budgetIds.map { id ->
                        singleUuid(connection, "SELECT client_transaction_id FROM budgets WHERE id = $id")
                    },
                    userCategoryCode = singleString(
                        connection,
                        "SELECT code FROM categories WHERE id = ${fixture.userCategoryId}"
                    ),
                )
            }
        }
        return captured
    }

    private fun FlywaySchemaTestSupport.SchemaContext.installValidV4Fixture(): V4Fixture =
        installV4Fixture("餐饮")

    private fun FlywaySchemaTestSupport.SchemaContext.installV4Fixture(budgetCategoryName: String): V4Fixture {
        flyway("3").migrate()
        val fixture = withConnection { connection ->
            val userId = connection.prepareStatement(
                """
                INSERT INTO users (username, password_hash, nickname)
                VALUES ('v5_history_user', 'legacy-hash', 'V5 History')
                RETURNING id
                """.trimIndent()
            ).use { statement ->
                statement.executeQuery().use { result ->
                    result.next()
                    result.getLong(1)
                }
            }
            val systemCategoryId = singleLong(
                connection,
                "SELECT id FROM categories WHERE name = '餐饮' AND type = 'EXPENSE' AND user_id IS NULL"
            )
            val userCategoryId = connection.prepareStatement(
                """
                INSERT INTO categories (name, icon, type, user_id)
                VALUES ('宠物', 'pet', 'EXPENSE', ?)
                RETURNING id
                """.trimIndent()
            ).use { statement ->
                statement.setLong(1, userId)
                statement.executeQuery().use { result ->
                    result.next()
                    result.getLong(1)
                }
            }
            val billIds = listOf("first", "second").map { remark ->
                connection.prepareStatement(
                    """
                    INSERT INTO bills (amount, category_id, bill_date, remark, user_id)
                    VALUES (12.50, ?, CURRENT_DATE, ?, ?)
                    RETURNING id
                    """.trimIndent()
                ).use { statement ->
                    statement.setLong(1, systemCategoryId)
                    statement.setString(2, remark)
                    statement.setLong(3, userId)
                    statement.executeQuery().use { result ->
                        result.next()
                        result.getLong(1)
                    }
                }
            }
            val budgetIds = listOf(budgetCategoryName, "交通").map { categoryName ->
                connection.prepareStatement(
                    """
                    INSERT INTO budgets (category_name, limit_amount, user_id)
                    VALUES (?, 100.00, ?)
                    RETURNING id
                    """.trimIndent()
                ).use { statement ->
                    statement.setString(1, categoryName)
                    statement.setLong(2, userId)
                    statement.executeQuery().use { result ->
                        result.next()
                        result.getLong(1)
                    }
                }
            }
            V4Fixture(userId, systemCategoryId, userCategoryId, billIds, budgetIds)
        }
        flyway("4").migrate()
        return fixture
    }

    private fun withSchema(block: (FlywaySchemaTestSupport.SchemaContext) -> Unit) {
        FlywaySchemaTestSupport(dataSource, environment).withRandomSchema(block)
    }

    private fun assertProtectedMigrationChecksums() {
        // V1-V3 previously recorded a CRLF checkout hash. These values protect the same Git LF blobs;
        // no migration content changed when the cross-platform baseline was corrected.
        val expected = linkedMapOf(
            "db/migration/V1__Init_Schema.sql" to
                "f3a4e350745fef2794d1ba3c695cfa6830658a44c5660b2ef002f76324c72a57",
            "db/migration/V2__Add_Income_Categories.sql" to
                "12432a01156ac5fa4adb423c085b526393e4b6983ecbe88c80d6f5e21633d908",
            "db/migration/V3__Add_Budget_Table.sql" to
                "a4d739c713f074e52d67fdcf2b2f2dca4e145718c5eebf4d95a8bc5bb9a5054e",
            "db/migration/V4__Add_Authentication_Schema.sql" to
                "c8bab8856c660f2bea65502a97c257a69e9528451ff5a048d32130ace609d9fc",
        )
        expected.forEach { (resource, sha256) ->
            val bytes = requireNotNull(javaClass.classLoader.getResourceAsStream(resource)).use { it.readAllBytes() }
            val actual = protectedMigrationSha256(bytes)
            assertEquals(sha256, actual, resource)
        }
    }

    private fun protectedMigrationSha256(utf8Bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(normalizeCrlfBytes(utf8Bytes))
            .joinToString("") { "%02x".format(it) }

    private fun normalizeCrlfBytes(utf8Bytes: ByteArray): ByteArray {
        val normalized = ByteArray(utf8Bytes.size)
        var readIndex = 0
        var writeIndex = 0
        while (readIndex < utf8Bytes.size) {
            if (
                utf8Bytes[readIndex] == '\r'.code.toByte() &&
                readIndex + 1 < utf8Bytes.size &&
                utf8Bytes[readIndex + 1] == '\n'.code.toByte()
            ) {
                normalized[writeIndex++] = '\n'.code.toByte()
                readIndex += 2
            } else {
                normalized[writeIndex++] = utf8Bytes[readIndex++]
            }
        }
        return normalized.copyOf(writeIndex)
    }

    private fun assertColumn(
        connection: Connection,
        table: String,
        column: String,
        nullable: Boolean,
        type: String,
    ) {
        connection.prepareStatement(
            """
            SELECT is_nullable, data_type
            FROM information_schema.columns
            WHERE table_schema = current_schema()
              AND table_name = ?
              AND column_name = ?
            """.trimIndent()
        ).use { statement ->
            statement.setString(1, table)
            statement.setString(2, column)
            statement.executeQuery().use { result ->
                assertTrue(result.next(), "$table.$column must exist")
                assertEquals(if (nullable) "YES" else "NO", result.getString("is_nullable"))
                assertEquals(type, result.getString("data_type"))
            }
        }
    }

    private fun columnExists(connection: Connection, table: String, column: String): Boolean =
        connection.prepareStatement(
            """
            SELECT EXISTS (
                SELECT 1
                FROM information_schema.columns
                WHERE table_schema = current_schema()
                  AND table_name = ?
                  AND column_name = ?
            )
            """.trimIndent()
        ).use { statement ->
            statement.setString(1, table)
            statement.setString(2, column)
            statement.executeQuery().use { result ->
                result.next()
                result.getBoolean(1)
            }
        }

    private fun hasUniqueConstraint(
        connection: Connection,
        schema: String,
        table: String,
        expectedColumns: List<String>,
    ): Boolean =
        connection.prepareStatement(
            """
            SELECT array_agg(attribute.attname ORDER BY key_column.ordinality)
            FROM pg_constraint constraint_row
            JOIN pg_class table_row ON table_row.oid = constraint_row.conrelid
            JOIN pg_namespace schema_row ON schema_row.oid = table_row.relnamespace
            CROSS JOIN LATERAL unnest(constraint_row.conkey) WITH ORDINALITY AS key_column(attnum, ordinality)
            JOIN pg_attribute attribute
              ON attribute.attrelid = table_row.oid
             AND attribute.attnum = key_column.attnum
            WHERE schema_row.nspname = ?
              AND table_row.relname = ?
              AND constraint_row.contype = 'u'
            GROUP BY constraint_row.oid
            """.trimIndent()
        ).use { statement ->
            statement.setString(1, schema)
            statement.setString(2, table)
            statement.executeQuery().use { result ->
                generateSequence { if (result.next()) result.getArray(1) else null }
                    .map { array -> (array.array as Array<*>).map { it.toString() } }
                    .any { it == expectedColumns }
            }
        }

    private fun hasCheckConstraint(
        connection: Connection,
        schema: String,
        table: String,
        fragment: String,
    ): Boolean =
        connection.prepareStatement(
            """
            SELECT pg_get_constraintdef(constraint_row.oid)
            FROM pg_constraint constraint_row
            JOIN pg_class table_row ON table_row.oid = constraint_row.conrelid
            JOIN pg_namespace schema_row ON schema_row.oid = table_row.relnamespace
            WHERE schema_row.nspname = ?
              AND table_row.relname = ?
              AND constraint_row.contype = 'c'
            """.trimIndent()
        ).use { statement ->
            statement.setString(1, schema)
            statement.setString(2, table)
            statement.executeQuery().use { result ->
                generateSequence { if (result.next()) result.getString(1) else null }
                    .any { it.replace("(", "").replace(")", "").contains(fragment) }
            }
        }

    private fun count(connection: Connection, table: String, where: String): Int =
        connection.createStatement().use { statement ->
            statement.executeQuery("SELECT COUNT(*) FROM $table WHERE $where").use { result ->
                result.next()
                result.getInt(1)
            }
        }

    private fun singleLong(connection: Connection, sql: String): Long =
        connection.createStatement().use { statement ->
            statement.executeQuery(sql).use { result ->
                assertTrue(result.next())
                result.getLong(1)
            }
        }

    private fun singleString(connection: Connection, sql: String): String =
        connection.createStatement().use { statement ->
            statement.executeQuery(sql).use { result ->
                assertTrue(result.next())
                result.getString(1)
            }
        }

    private fun singleUuid(connection: Connection, sql: String): UUID =
        connection.createStatement().use { statement ->
            statement.executeQuery(sql).use { result ->
                assertTrue(result.next())
                result.getObject(1, UUID::class.java)
            }
        }

    private data class V4Fixture(
        val userId: Long,
        val systemCategoryId: Long,
        val userCategoryId: Long,
        val billIds: List<Long>,
        val budgetIds: List<Long>,
    )

    private data class BillSyncRow(
        val id: Long,
        val clientTransactionId: UUID,
        val lastMutationId: UUID,
        val bookKey: String,
        val version: Long,
    )

    private data class BudgetSyncRow(
        val id: Long,
        val clientTransactionId: UUID,
        val categoryCode: String,
        val lastMutationId: UUID,
        val bookKey: String,
        val version: Long,
    )

    private data class SyntheticIds(
        val billClientIds: List<UUID>,
        val billMutationIds: List<UUID>,
        val budgetMutationIds: List<UUID>,
        val budgetClientIds: List<UUID>,
        val userCategoryCode: String,
    )

    private companion object {
        const val SYNTHETIC_UUID_VERSION = 15
    }
}
