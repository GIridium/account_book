package com.example.app.service

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class IdentifierNormalizerTest {
    private val normalizer = IdentifierNormalizer()

    @Test
    fun `username uses NFKC trim and Locale ROOT lowercase`() {
        assertEquals("alice", normalizer.username("  ＡＬＩＣＥ  "))
    }

    @Test
    fun `email normalization does not apply provider aliases`() {
        assertEquals(
            "alice.smith+receipts@example.com",
            normalizer.email(" Alice.Smith+receipts@Example.COM "),
        )
    }

    @Test
    fun `username containing at sign is rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            normalizer.username("alice@example.com")
        }
    }
}
