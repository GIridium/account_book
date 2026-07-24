package com.example.app.migration

import com.example.app.support.TestDatabaseTargetValidator
import org.flywaydb.core.Flyway
import org.flywaydb.core.api.MigrationVersion
import org.springframework.core.env.Environment
import java.sql.Connection
import java.util.UUID
import javax.sql.DataSource

class FlywaySchemaTestSupport(
    private val dataSource: DataSource,
    environment: Environment,
) {
    private val testDatabaseUrl = environment.getRequiredProperty("TEST_DB_URL")

    init {
        val username = environment.getRequiredProperty("TEST_DB_USERNAME")
        TestDatabaseTargetValidator.validate(testDatabaseUrl, username)

        val actualDatabase = dataSource.connection.use { connection ->
            connection.createStatement().use { statement ->
                statement.executeQuery("SELECT current_database()").use { resultSet ->
                    check(resultSet.next()) {
                        "Unsafe test database target: current_database() returned no result."
                    }
                    resultSet.getString(1)
                }
            }
        }
        check(actualDatabase == "account_book_test") {
            "Unsafe test database target: expected actual database account_book_test."
        }
    }

    fun withRandomSchema(block: (SchemaContext) -> Unit) {
        synchronized(TEST_DB_URL_LOCK) {
            val schema = "auth_migration_" + UUID.randomUUID().toString().replace("-", "")
            requireSafeSchema(schema)
            val previousTestDatabaseUrl = System.getProperty("TEST_DB_URL")
            val schemaScopedUrl = testDatabaseUrl +
                if (testDatabaseUrl.contains("?")) "&currentSchema=$schema" else "?currentSchema=$schema"

            dataSource.connection.use { connection ->
                connection.createStatement().use { statement ->
                    statement.execute("""CREATE SCHEMA "$schema"""")
                }
            }

            try {
                System.setProperty("TEST_DB_URL", schemaScopedUrl)
                block(SchemaContext(schema, dataSource))
            } finally {
                if (previousTestDatabaseUrl == null) {
                    System.clearProperty("TEST_DB_URL")
                } else {
                    System.setProperty("TEST_DB_URL", previousTestDatabaseUrl)
                }
                requireSafeSchema(schema)
                dataSource.connection.use { connection ->
                    connection.createStatement().use { statement ->
                        statement.execute("""DROP SCHEMA "$schema" CASCADE""")
                    }
                }
            }
        }
    }

    class SchemaContext internal constructor(
        val schema: String,
        private val dataSource: DataSource,
    ) {
        val quotedSchema: String = """"$schema""""

        fun flyway(target: String? = null): Flyway {
            val configuration = Flyway.configure()
                .dataSource(dataSource)
                .locations("classpath:db/migration")
                .schemas(schema)
                .defaultSchema(schema)
                .createSchemas(false)

            if (target != null) {
                configuration.target(MigrationVersion.fromVersion(target))
            }
            return configuration.load()
        }

        fun <T> withConnection(block: (Connection) -> T): T =
            dataSource.connection.use { connection ->
                connection.createStatement().use { statement ->
                    statement.execute("""SET search_path TO "$schema"""")
                }
                try {
                    block(connection)
                } finally {
                    connection.createStatement().use { statement ->
                        statement.execute("RESET search_path")
                    }
                }
            }
    }

    private companion object {
        val SCHEMA_PATTERN = Regex("""auth_migration_[0-9a-f]{32}""")
        val TEST_DB_URL_LOCK = Any()

        fun requireSafeSchema(schema: String) {
            require(SCHEMA_PATTERN.matches(schema)) {
                "Refusing to create or drop an unexpected migration test schema."
            }
        }
    }
}
