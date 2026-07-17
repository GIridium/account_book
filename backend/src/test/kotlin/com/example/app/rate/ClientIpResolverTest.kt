package com.example.app.rate

import com.example.app.config.AuthProperties
import com.example.app.service.ClientIpResolver
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.mock.web.MockHttpServletRequest

class ClientIpResolverTest {
    @Test
    fun `defaults to remote address and ignores untrusted forwarded header`() {
        val request = MockHttpServletRequest().apply {
            remoteAddr = "203.0.113.10"
            addHeader("X-Forwarded-For", "198.51.100.1")
        }

        assertEquals("203.0.113.10", ClientIpResolver(properties()).resolve(request))
    }

    @Test
    fun `uses cleaned first address only for configured trusted proxy`() {
        val request = MockHttpServletRequest().apply {
            remoteAddr = "10.0.0.10"
            addHeader("X-Forwarded-For", "198.51.100.7, 10.0.0.10")
        }

        assertEquals(
            "198.51.100.7",
            ClientIpResolver(properties(setOf("10.0.0.10"))).resolve(request),
        )
    }

    private fun properties(trusted: Set<String> = emptySet()) = AuthProperties(
        jwtIssuer = "https://issuer.test",
        jwtAudience = "account-book-api",
        jwtActiveKid = "test-key",
        jwtPrivateKeyPkcs8 = "test",
        jwtPublicKeys = listOf(AuthProperties.TrustedPublicKey("test-key", "test")),
        codePepper = "test-code-pepper",
        rateLimitPepper = "test-rate-pepper",
        requireHttps = false,
        mailFrom = "noreply@example.test",
        trustedProxyAddresses = trusted,
    )
}
