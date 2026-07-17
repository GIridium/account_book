package com.example.app.support

import java.net.URI

object TestDatabaseTargetValidator {

    private const val EXPECTED_PORT = 15433
    private const val EXPECTED_DATABASE = "account_book_test"
    private const val EXPECTED_USERNAME = "account_book_test"
    private val EXPECTED_HOSTS = setOf("localhost", "127.0.0.1")

    fun validate(jdbcUrl: String, username: String) {
        val uri = parsePostgresUri(jdbcUrl)
        val database = uri.path.orEmpty().removePrefix("/")

        if (
            uri.host !in EXPECTED_HOSTS ||
            uri.port != EXPECTED_PORT ||
            database != EXPECTED_DATABASE ||
            username != EXPECTED_USERNAME
        ) {
            throw unsafeTarget()
        }
    }

    private fun parsePostgresUri(jdbcUrl: String): URI {
        if (jdbcUrl.isBlank() || !jdbcUrl.startsWith("jdbc:postgresql://")) {
            throw unsafeTarget()
        }

        return try {
            URI(jdbcUrl.removePrefix("jdbc:")).also { uri ->
                if (uri.scheme != "postgresql" || uri.host == null) {
                    throw unsafeTarget()
                }
            }
        } catch (error: IllegalStateException) {
            throw error
        } catch (_: Exception) {
            throw unsafeTarget()
        }
    }

    private fun unsafeTarget(): IllegalStateException =
        IllegalStateException(
            "Unsafe test database target: expected host localhost or 127.0.0.1, " +
                "port $EXPECTED_PORT, database $EXPECTED_DATABASE, username $EXPECTED_USERNAME."
        )
}
