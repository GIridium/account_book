package com.example.app.support

import org.junit.jupiter.api.Assertions.assertDoesNotThrow
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TestDatabaseTargetValidatorTest {

    @Test
    fun `accepts localhost test database target`() {
        assertDoesNotThrow {
            TestDatabaseTargetValidator.validate(
                "jdbc:postgresql://localhost:15433/account_book_test",
                "account_book_test"
            )
        }
    }

    @Test
    fun `accepts loopback address test database target`() {
        assertDoesNotThrow {
            TestDatabaseTargetValidator.validate(
                "jdbc:postgresql://127.0.0.1:15433/account_book_test",
                "account_book_test"
            )
        }
    }

    @Test
    fun `rejects host port 5432`() {
        assertUnsafeTarget("jdbc:postgresql://localhost:5432/account_book_test", "account_book_test")
    }

    @Test
    fun `rejects development port`() {
        assertUnsafeTarget("jdbc:postgresql://localhost:15432/account_book_test", "account_book_test")
    }

    @Test
    fun `rejects development database`() {
        assertUnsafeTarget("jdbc:postgresql://localhost:15433/account_book", "account_book_test")
    }

    @Test
    fun `rejects development username`() {
        assertUnsafeTarget("jdbc:postgresql://localhost:15433/account_book_test", "account_book_dev")
    }

    @Test
    fun `rejects non-loopback host without exposing query secrets`() {
        val secret = "do_not_expose_this_password"
        val error = assertThrows(IllegalStateException::class.java) {
            TestDatabaseTargetValidator.validate(
                "jdbc:postgresql://database.example.com:15433/account_book_test?password=$secret",
                "account_book_test"
            )
        }

        assertSafeError(error, secret)
    }

    @Test
    fun `rejects URL without explicit port`() {
        assertUnsafeTarget("jdbc:postgresql://localhost/account_book_test", "account_book_test")
    }

    @Test
    fun `rejects malformed blank and non-PostgreSQL URLs`() {
        listOf(
            "",
            " ",
            "not-a-jdbc-url",
            "jdbc:h2:mem:account_book_test",
            "jdbc:postgresql://"
        ).forEach { jdbcUrl ->
            assertUnsafeTarget(jdbcUrl, "account_book_test")
        }
    }

    @Test
    fun `error describes only the expected safe target`() {
        val secret = "another_password_that_must_not_leak"
        val error = assertThrows(IllegalStateException::class.java) {
            TestDatabaseTargetValidator.validate(
                "jdbc:postgresql://database.example.com:5432/account_book?password=$secret",
                "account_book_dev"
            )
        }

        assertSafeError(error, secret)
    }

    private fun assertUnsafeTarget(jdbcUrl: String, username: String) {
        val error = assertThrows(IllegalStateException::class.java) {
            TestDatabaseTargetValidator.validate(jdbcUrl, username)
        }

        assertSafeError(error)
    }

    private fun assertSafeError(error: IllegalStateException, secret: String? = null) {
        val message = error.message.orEmpty()
        assertTrue(message.contains("localhost or 127.0.0.1"))
        assertTrue(message.contains("15433"))
        assertTrue(message.contains("account_book_test"))
        assertFalse(message.contains("password", ignoreCase = true))
        if (secret != null) {
            assertFalse(message.contains(secret))
        }
    }
}
