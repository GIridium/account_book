package com.example.app.security

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class Argon2PasswordHasherTest {
    private val hasher = Argon2PasswordHasher()

    @Test
    fun `ten and one hundred twenty eight code point passwords are accepted`() {
        assertTrue(hasher.matches("a".repeat(10), hasher.hash("a".repeat(10))))
        assertTrue(hasher.matches("密".repeat(128), hasher.hash("密".repeat(128))))
    }

    @Test
    fun `passwords outside code point bounds are rejected before hashing`() {
        assertThrows(IllegalArgumentException::class.java) { hasher.hash("a".repeat(9)) }
        assertThrows(IllegalArgumentException::class.java) { hasher.hash("a".repeat(129)) }
    }

    @Test
    fun `argon2id hashes use random salts`() {
        val first = hasher.hash("correct horse battery staple")
        val second = hasher.hash("correct horse battery staple")

        assertTrue(first.startsWith("\$argon2id\$"))
        assertTrue(second.startsWith("\$argon2id\$"))
        assertNotEquals(first, second)
        assertTrue(hasher.matches("correct horse battery staple", first))
        assertFalse(hasher.matches("wrong password", first))
    }
}
