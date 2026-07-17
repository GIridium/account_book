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

    private fun properties(
        issuer: String = "https://issuer.test",
        activeKid: String = "test-key",
        privateKey: String = "invalid-unless-overridden",
        publicKey: String = "invalid-unless-overridden",
        codePepper: String = "test-code-pepper",
        rateLimitPepper: String = "test-rate-pepper",
    ) = AuthProperties(
        jwtIssuer = issuer,
        jwtAudience = "account-book-api",
        jwtActiveKid = activeKid,
        jwtPrivateKeyPkcs8 = privateKey,
        jwtPublicKeys = listOf(AuthProperties.TrustedPublicKey("test-key", publicKey)),
        codePepper = codePepper,
        rateLimitPepper = rateLimitPepper,
        requireHttps = false,
        mailFrom = "noreply@example.test",
    )

    private fun rsaKeyPair() =
        KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
}
