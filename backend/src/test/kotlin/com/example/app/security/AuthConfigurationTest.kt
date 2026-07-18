package com.example.app.security

import com.example.app.config.AuthProperties
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.security.KeyPairGenerator
import java.util.Base64

class AuthConfigurationTest {

    @Test
    fun `valid rsa configuration loads matching active key`() {
        val keyPair = rsaKeyPair()
        val properties = properties(
            privateKey = Base64.getEncoder().encodeToString(keyPair.private.encoded),
            publicKey = Base64.getEncoder().encodeToString(keyPair.public.encoded),
        )

        val material = JwtKeyMaterialLoader(properties).load()

        assertEquals("test-key", material.activeKid)
        assertEquals(1, material.publicKeys.size)
    }

    @Test
    fun `blank required authentication configuration is rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            properties(issuer = "").validate()
        }
        assertThrows(IllegalArgumentException::class.java) {
            properties(codePepper = "").validate()
        }
        assertThrows(IllegalArgumentException::class.java) {
            properties(rateLimitPepper = "").validate()
        }
    }

    @Test
    fun `unknown active kid and mismatched rsa pair are rejected`() {
        val first = rsaKeyPair()
        val second = rsaKeyPair()

        assertThrows(IllegalArgumentException::class.java) {
            JwtKeyMaterialLoader(
                properties(
                    activeKid = "missing",
                    privateKey = Base64.getEncoder().encodeToString(first.private.encoded),
                    publicKey = Base64.getEncoder().encodeToString(first.public.encoded),
                )
            ).load()
        }
        assertThrows(IllegalArgumentException::class.java) {
            JwtKeyMaterialLoader(
                properties(
                    privateKey = Base64.getEncoder().encodeToString(first.private.encoded),
                    publicKey = Base64.getEncoder().encodeToString(second.public.encoded),
                )
            ).load()
        }
    }

    @Test
    fun `rsa keys shorter than 2048 bits are rejected`() {
        val weak = rsaKeyPair(1024)
        assertThrows(IllegalArgumentException::class.java) {
            JwtKeyMaterialLoader(
                properties(
                    privateKey = Base64.getEncoder().encodeToString(weak.private.encoded),
                    publicKey = Base64.getEncoder().encodeToString(weak.public.encoded),
                )
            ).load()
        }
    }

    @Test
    fun `duplicate trusted kid is rejected before map construction`() {
        val pair = rsaKeyPair()
        val encodedPublic = Base64.getEncoder().encodeToString(pair.public.encoded)
        assertThrows(IllegalArgumentException::class.java) {
            JwtKeyMaterialLoader(
                properties(
                    privateKey = Base64.getEncoder().encodeToString(pair.private.encoded),
                    publicKey = encodedPublic,
                    publicKeys = listOf(
                        AuthProperties.TrustedPublicKey("test-key", encodedPublic),
                        AuthProperties.TrustedPublicKey("test-key", encodedPublic),
                    ),
                )
            ).load()
        }
    }

    @Test
    fun `both peppers require 32 utf8 bytes and distinct values`() {
        assertThrows(IllegalArgumentException::class.java) {
            properties(codePepper = "a".repeat(31)).validate()
        }
        assertThrows(IllegalArgumentException::class.java) {
            properties(rateLimitPepper = "界".repeat(10)).validate()
        }
        val shared = "s".repeat(32)
        assertThrows(IllegalArgumentException::class.java) {
            properties(codePepper = shared, rateLimitPepper = shared).validate()
        }
        properties(
            codePepper = "c".repeat(32),
            rateLimitPepper = "r".repeat(32),
        ).validate()
    }

    private fun properties(
        issuer: String = "https://issuer.test",
        activeKid: String = "test-key",
        privateKey: String = "invalid-unless-overridden",
        publicKey: String = "invalid-unless-overridden",
        codePepper: String = "test-code-pepper-value-32-bytes!!",
        rateLimitPepper: String = "test-rate-pepper-value-32-bytes!!",
        publicKeys: List<AuthProperties.TrustedPublicKey>? = null,
    ) = AuthProperties(
        jwtIssuer = issuer,
        jwtAudience = "account-book-api",
        jwtActiveKid = activeKid,
        jwtPrivateKeyPkcs8 = privateKey,
        jwtPublicKeys = publicKeys
            ?: listOf(AuthProperties.TrustedPublicKey("test-key", publicKey)),
        codePepper = codePepper,
        rateLimitPepper = rateLimitPepper,
        requireHttps = false,
        mailFrom = "noreply@example.test",
    )

    private fun rsaKeyPair(bits: Int = 2048) =
        KeyPairGenerator.getInstance("RSA").apply { initialize(bits) }.generateKeyPair()
}
