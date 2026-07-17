package com.example.app.support

import org.springframework.boot.autoconfigure.flyway.FlywayMigrationStrategy
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.core.env.Environment

@TestConfiguration(proxyBeanMethods = false)
class TestDatabaseSafetyConfig {

    @Bean
    fun safeFlywayMigrationStrategy(environment: Environment): FlywayMigrationStrategy =
        FlywayMigrationStrategy { flyway ->
            val jdbcUrl = environment.getRequiredProperty("TEST_DB_URL")
            val username = environment.getRequiredProperty("TEST_DB_USERNAME")

            TestDatabaseTargetValidator.validate(jdbcUrl, username)

            val actualDatabase = flyway.configuration.dataSource.connection.use { connection ->
                connection.createStatement().use { statement ->
                    statement.executeQuery("SELECT current_database()").use { resultSet ->
                        if (!resultSet.next()) {
                            throw IllegalStateException(
                                "Unsafe test database target: current_database() returned no result."
                            )
                        }
                        resultSet.getString(1)
                    }
                }
            }

            if (actualDatabase != "account_book_test") {
                throw IllegalStateException(
                    "Unsafe test database target: expected actual database account_book_test, " +
                        "but connected to $actualDatabase."
                )
            }

            flyway.migrate()
        }
}
