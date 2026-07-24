package com.example.app.migration

import com.example.app.support.PostgresIntegrationTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.core.env.Environment
import java.sql.Connection
import java.sql.SQLException
import java.time.Instant
import java.util.UUID
import javax.sql.DataSource

@PostgresIntegrationTest
class AuthenticationMigrationTest {

    @Autowired
    private lateinit var dataSource: DataSource

    @Autowired
    private lateinit var environment: Environment

    @Test
    fun `empty schema migrates through V4`() = withSchema { context ->
        context.flyway("4").migrate()

        assertEquals("4", context.flyway().info().current().version.toString())
    }

    @Test
    fun `V1 to V3 schema upgrades to V4 without losing legacy data`() = withSchema { context ->
        context.flyway("3").migrate()

        val legacyUserId = context.withConnection { connection ->
            insertLegacyFixture(connection)
        }

        context.flyway().migrate()

        context.withConnection { connection ->
            connection.prepareStatement(
                """
                SELECT account_status, email, email_normalized
                FROM users
                WHERE id = ?
                """.trimIndent()
            ).use { statement ->
                statement.setLong(1, legacyUserId)
                statement.executeQuery().use { result ->
                    assertTrue(result.next())
                    assertEquals("LEGACY", result.getString("account_status"))
                    assertNull(result.getString("email"))
                    assertNull(result.getString("email_normalized"))
                }
            }
            assertEquals(1, count(connection, "bills"))
            assertEquals(1, count(connection, "budgets"))
        }
    }

    @Test
    fun `V3 case colliding usernames migrate to distinct legacy namespace`() = withSchema { context ->
        context.flyway("3").migrate()

        val aliceId = context.withConnection { connection ->
            insertLegacyUser(connection, "Alice")
        }
        val lowerAliceId = context.withConnection { connection ->
            insertLegacyUser(connection, "alice")
        }

        context.flyway().migrate()

        context.withConnection { connection ->
            assertLegacyIdentity(connection, aliceId, "Alice")
            assertLegacyIdentity(connection, lowerAliceId, "alice")
        }
    }

    @Test
    fun `V3 username containing at sign migrates as legacy with business relationships`() = withSchema { context ->
        context.flyway("3").migrate()

        val legacyUserId = context.withConnection { connection ->
            insertLegacyFixture(connection, "legacy@example.com")
        }

        context.flyway().migrate()

        context.withConnection { connection ->
            assertLegacyIdentity(connection, legacyUserId, "legacy@example.com")
            assertEquals(
                legacyUserId,
                singleLong(connection, "SELECT user_id FROM bills WHERE remark = 'legacy bill'"),
            )
            assertEquals(
                legacyUserId,
                singleLong(connection, "SELECT user_id FROM budgets WHERE category_name = '餐饮'"),
            )
        }
    }

    @Test
    fun `V4 enforces normalized username and email uniqueness`() = withSchema { context ->
        context.flyway().migrate()

        context.withConnection { connection ->
            insertAuthUser(connection, "Alice", "alice", "alice@example.com")

            assertThrows(SQLException::class.java) {
                insertAuthUser(connection, "ALICE-2", "alice", "alice2@example.com")
            }
            assertThrows(SQLException::class.java) {
                insertAuthUser(connection, "Bob", "bob", "alice@example.com")
            }
        }
    }

    @Test
    fun `V4 rejects active user without verified email`() = withSchema { context ->
        context.flyway().migrate()

        context.withConnection { connection ->
            assertThrows(SQLException::class.java) {
                insertUserWithState(
                    connection = connection,
                    username = "Alice",
                    usernameNormalized = "alice",
                    email = "alice@example.com",
                    emailNormalized = "alice@example.com",
                    accountStatus = "ACTIVE",
                    emailVerifiedAt = null,
                )
            }
        }
    }

    @Test
    fun `V4 rejects username containing at sign`() = withSchema { context ->
        context.flyway().migrate()

        context.withConnection { connection ->
            assertThrows(SQLException::class.java) {
                insertUserWithState(
                    connection = connection,
                    username = "alice@example.com",
                    usernameNormalized = "alice@example.com",
                    email = "alice@example.com",
                    emailNormalized = "alice@example.com",
                    accountStatus = "PENDING_VERIFICATION",
                    emailVerifiedAt = null,
                )
            }
        }
    }

    @Test
    fun `V4 rejects non legacy user without email`() = withSchema { context ->
        context.flyway().migrate()

        context.withConnection { connection ->
            assertThrows(SQLException::class.java) {
                insertUserWithState(
                    connection = connection,
                    username = "Alice",
                    usernameNormalized = "alice",
                    email = null,
                    emailNormalized = null,
                    accountStatus = "PENDING_VERIFICATION",
                    emailVerifiedAt = null,
                )
            }
        }
    }

    @Test
    fun `V4 allows only one active refresh token per session`() = withSchema { context ->
        context.flyway().migrate()

        context.withConnection { connection ->
            val userId = insertAuthUser(connection, "Alice", "alice", "alice@example.com")
            val sessionId = insertSession(connection, userId)
            insertRefreshToken(connection, UUID.randomUUID(), sessionId, "ACTIVE")

            assertThrows(SQLException::class.java) {
                insertRefreshToken(connection, UUID.randomUUID(), sessionId, "ACTIVE")
            }
        }
    }

    @Test
    fun `V4 keeps refresh token primary key without duplicate unique index`() = withSchema { context ->
        context.flyway().migrate()

        context.withConnection { connection ->
            val primaryKeyCount = constraintCount(connection, context.schema, "p")
            val standaloneUniqueCount = constraintCount(connection, context.schema, "u")

            assertEquals(1, primaryKeyCount)
            assertEquals(0, standaloneUniqueCount)
        }
    }

    @Test
    fun `V4 foreign keys preserve refresh token retention order`() = withSchema { context ->
        context.flyway().migrate()

        context.withConnection { connection ->
            val userId = insertAuthUser(connection, "Alice", "alice", "alice@example.com")
            val sessionId = insertSession(connection, userId)
            val successorId = UUID.randomUUID()
            val predecessorId = UUID.randomUUID()
            insertRefreshToken(connection, successorId, sessionId, "ACTIVE")
            insertRefreshToken(
                connection,
                predecessorId,
                sessionId,
                "USED",
                replacedBy = successorId,
            )

            assertThrows(SQLException::class.java) {
                deleteById(connection, "refresh_tokens", successorId)
            }
            assertThrows(SQLException::class.java) {
                deleteById(connection, "auth_sessions", sessionId)
            }

            deleteById(connection, "refresh_tokens", predecessorId)
            deleteById(connection, "refresh_tokens", successorId)
            deleteById(connection, "auth_sessions", sessionId)
        }
    }

    private fun withSchema(block: (FlywaySchemaTestSupport.SchemaContext) -> Unit) {
        FlywaySchemaTestSupport(dataSource, environment).withRandomSchema(block)
    }

    private fun insertLegacyFixture(
        connection: Connection,
        username: String = "default_user",
    ): Long {
        val userId = insertLegacyUser(connection, username)

        val categoryId = connection.prepareStatement(
            "SELECT id FROM categories WHERE name = '餐饮' AND user_id IS NULL LIMIT 1"
        ).use { statement ->
            statement.executeQuery().use { result ->
                result.next()
                result.getLong(1)
            }
        }

        connection.prepareStatement(
            """
            INSERT INTO bills (amount, category_id, bill_date, remark, user_id)
            VALUES (12.50, ?, CURRENT_DATE, 'legacy bill', ?)
            """.trimIndent()
        ).use { statement ->
            statement.setLong(1, categoryId)
            statement.setLong(2, userId)
            statement.executeUpdate()
        }
        connection.prepareStatement(
            """
            INSERT INTO budgets (category_name, limit_amount, user_id)
            VALUES ('餐饮', 100.00, ?)
            """.trimIndent()
        ).use { statement ->
            statement.setLong(1, userId)
            statement.executeUpdate()
        }
        return userId
    }

    private fun insertLegacyUser(connection: Connection, username: String): Long =
        connection.prepareStatement(
            """
            INSERT INTO users (username, password_hash, nickname)
            VALUES (?, 'legacy-password-hash', ?)
            RETURNING id
            """.trimIndent()
        ).use { statement ->
            statement.setString(1, username)
            statement.setString(2, username)
            statement.executeQuery().use { result ->
                result.next()
                result.getLong(1)
            }
        }

    private fun assertLegacyIdentity(connection: Connection, userId: Long, username: String) {
        connection.prepareStatement(
            """
            SELECT username, username_normalized, account_status
            FROM users
            WHERE id = ?
            """.trimIndent()
        ).use { statement ->
            statement.setLong(1, userId)
            statement.executeQuery().use { result ->
                assertTrue(result.next())
                assertEquals(username, result.getString("username"))
                assertEquals("legacy:$userId", result.getString("username_normalized"))
                assertEquals("LEGACY", result.getString("account_status"))
            }
        }
    }

    private fun singleLong(connection: Connection, sql: String): Long =
        connection.createStatement().use { statement ->
            statement.executeQuery(sql).use { result ->
                assertTrue(result.next())
                result.getLong(1)
            }
        }

    private fun insertAuthUser(
        connection: Connection,
        username: String,
        usernameNormalized: String,
        emailNormalized: String,
    ): Long = insertUserWithState(
        connection = connection,
        username = username,
        usernameNormalized = usernameNormalized,
        email = emailNormalized,
        emailNormalized = emailNormalized,
        accountStatus = "PENDING_VERIFICATION",
        emailVerifiedAt = null,
    )

    private fun insertUserWithState(
        connection: Connection,
        username: String,
        usernameNormalized: String,
        email: String?,
        emailNormalized: String?,
        accountStatus: String,
        emailVerifiedAt: Instant?,
    ): Long =
        connection.prepareStatement(
            """
            INSERT INTO users (
                username, username_normalized, email, email_normalized,
                password_hash, nickname, account_status, email_verified_at,
                password_changed_at, created_at, updated_at
            )
            VALUES (?, ?, ?, ?, 'argon2id-hash', ?, ?, ?,
                    CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
            RETURNING id
            """.trimIndent()
        ).use { statement ->
            statement.setString(1, username)
            statement.setString(2, usernameNormalized)
            statement.setString(3, email)
            statement.setString(4, emailNormalized)
            statement.setString(5, username)
            statement.setString(6, accountStatus)
            statement.setObject(7, emailVerifiedAt)
            statement.executeQuery().use { result ->
                result.next()
                result.getLong(1)
            }
        }

    private fun insertSession(connection: Connection, userId: Long): UUID {
        val sessionId = UUID.randomUUID()
        connection.prepareStatement(
            """
            INSERT INTO auth_sessions (
                id, user_id, device_id_hash, device_name,
                created_at, last_used_at, expires_at
            )
            VALUES (?, ?, ?, 'migration test', CURRENT_TIMESTAMP,
                    CURRENT_TIMESTAMP, CURRENT_TIMESTAMP + INTERVAL '30 days')
            """.trimIndent()
        ).use { statement ->
            statement.setObject(1, sessionId)
            statement.setLong(2, userId)
            statement.setBytes(3, ByteArray(32) { 7 })
            statement.executeUpdate()
        }
        return sessionId
    }

    private fun insertRefreshToken(
        connection: Connection,
        tokenId: UUID,
        sessionId: UUID,
        status: String,
        replacedBy: UUID? = null,
    ) {
        connection.prepareStatement(
            """
            INSERT INTO refresh_tokens (
                id, session_id, secret_hash, status, created_at, expires_at,
                used_at, replaced_by
            )
            VALUES (?, ?, ?, ?, CURRENT_TIMESTAMP,
                    CURRENT_TIMESTAMP + INTERVAL '30 days',
                    CASE WHEN ? = 'USED' THEN CURRENT_TIMESTAMP ELSE NULL END,
                    ?)
            """.trimIndent()
        ).use { statement ->
            statement.setObject(1, tokenId)
            statement.setObject(2, sessionId)
            statement.setBytes(3, ByteArray(32) { 9 })
            statement.setString(4, status)
            statement.setString(5, status)
            statement.setObject(6, replacedBy)
            statement.executeUpdate()
        }
    }

    private fun count(connection: Connection, table: String): Int =
        connection.createStatement().use { statement ->
            statement.executeQuery("SELECT COUNT(*) FROM $table").use { result ->
                result.next()
                result.getInt(1)
            }
        }

    private fun constraintCount(connection: Connection, schema: String, type: String): Int =
        connection.prepareStatement(
            """
            SELECT COUNT(*)
            FROM pg_constraint constraint_row
            JOIN pg_class table_row ON table_row.oid = constraint_row.conrelid
            JOIN pg_namespace schema_row ON schema_row.oid = table_row.relnamespace
            WHERE schema_row.nspname = ?
              AND table_row.relname = 'refresh_tokens'
              AND constraint_row.contype = ?
            """.trimIndent()
        ).use { statement ->
            statement.setString(1, schema)
            statement.setString(2, type)
            statement.executeQuery().use { result ->
                result.next()
                result.getInt(1)
            }
        }

    private fun deleteById(connection: Connection, table: String, id: UUID) {
        connection.prepareStatement("DELETE FROM $table WHERE id = ?").use { statement ->
            statement.setObject(1, id)
            statement.executeUpdate()
        }
    }
}
