package com.example.app.security

import com.example.app.config.AuthProperties
import com.nimbusds.jose.JOSEObjectType
import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.JWSHeader
import com.nimbusds.jose.crypto.RSASSASigner
import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.SignedJWT
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.springframework.security.oauth2.jwt.JwtException
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.Date
import java.util.UUID

class JwtTokenServiceTest {
    private val now = Instant.parse("2026-07-18T08:00:00Z")
    private val clock = Clock.fixed(now, ZoneOffset.UTC)
    private val keyPair = KeyPairGenerator.getInstance("RSA")
        .apply { initialize(2048) }
        .generateKeyPair()
    private val properties = AuthProperties(
        jwtIssuer = "https://issuer.test",
        jwtAudience = "account-book-api",
        jwtActiveKid = "test-key",
        jwtPrivateKeyPkcs8 = "provided-directly",
        jwtPublicKeys = listOf(AuthProperties.TrustedPublicKey("test-key", "provided-directly")),
        codePepper = "test-code-pepper",
        rateLimitPepper = "test-rate-pepper",
        requireHttps = false,
        mailFrom = "noreply@example.test",
    )
    private val material = JwtKeyMaterial(
        activeKid = "test-key",
        privateKey = keyPair.private as RSAPrivateKey,
        publicKeys = mapOf("test-key" to keyPair.public as RSAPublicKey),
    )
    private val service = JwtTokenService(properties, material, clock)

    @Test
    fun `issued access token has fixed header claims and lifetime`() {
        val sessionId = UUID.randomUUID()

        val issued = service.issueAccessToken(42L, sessionId)
        val parsed = SignedJWT.parse(issued.value)
        val decoded = service.decode(issued.value)

        assertEquals(JWSAlgorithm.RS256, parsed.header.algorithm)
        assertEquals(JOSEObjectType("at+jwt"), parsed.header.type)
        assertEquals("test-key", parsed.header.keyID)
        assertEquals("42", decoded.subject)
        assertEquals(sessionId.toString(), decoded.getClaimAsString("sid"))
        assertEquals("account:read account:write", decoded.getClaimAsString("scope"))
        assertEquals(900, issued.expiresInSeconds)
        assertEquals(now.plusSeconds(900), issued.expiresAt)
    }

    @Test
    fun `decoder rejects wrong issuer audience kid type and missing required claim`() {
        assertThrows(JwtException::class.java) {
            service.decode(customToken(issuer = "https://wrong.test"))
        }
        assertThrows(JwtException::class.java) {
            service.decode(customToken(audience = "wrong-api"))
        }
        assertThrows(JwtException::class.java) {
            service.decode(customToken(kid = "unknown"))
        }
        assertThrows(JwtException::class.java) {
            service.decode(customToken(type = "JWT"))
        }
        assertThrows(JwtException::class.java) {
            service.decode(customToken(includeScope = false))
        }
    }

    @Test
    fun `decoder rejects expired future and overlong tokens`() {
        assertThrows(JwtException::class.java) {
            service.decode(customToken(issuedAt = now.minusSeconds(1000), expiresAt = now.minusSeconds(40)))
        }
        assertThrows(JwtException::class.java) {
            service.decode(customToken(notBefore = now.plusSeconds(31)))
        }
        assertThrows(JwtException::class.java) {
            service.decode(customToken(expiresAt = now.plusSeconds(901)))
        }
    }

    @Test
    fun `current user provider reads only verified jwt subject and session`() {
        val sessionId = UUID.randomUUID()
        val jwt = Jwt.withTokenValue("test-only-token")
            .header("alg", "RS256")
            .subject("42")
            .claim("sid", sessionId.toString())
            .issuedAt(now)
            .expiresAt(now.plusSeconds(900))
            .build()
        SecurityContextHolder.getContext().authentication = JwtAuthenticationToken(jwt)
        try {
            val provider = SecurityContextCurrentUserProvider()
            assertEquals(42L, provider.currentUserId())
            assertEquals(sessionId, provider.currentSessionId())
        } finally {
            SecurityContextHolder.clearContext()
        }
    }

    private fun customToken(
        issuer: String = properties.jwtIssuer,
        audience: String = properties.jwtAudience,
        kid: String = material.activeKid,
        type: String = "at+jwt",
        issuedAt: Instant = now,
        notBefore: Instant = issuedAt,
        expiresAt: Instant = issuedAt.plusSeconds(900),
        includeScope: Boolean = true,
    ): String {
        val claims = JWTClaimsSet.Builder()
            .issuer(issuer)
            .audience(audience)
            .subject("42")
            .claim("sid", UUID.randomUUID().toString())
            .jwtID(UUID.randomUUID().toString())
            .issueTime(Date.from(issuedAt))
            .notBeforeTime(Date.from(notBefore))
            .expirationTime(Date.from(expiresAt))
        if (includeScope) {
            claims.claim("scope", "account:read account:write")
        }
        return SignedJWT(
            JWSHeader.Builder(JWSAlgorithm.RS256)
                .type(JOSEObjectType(type))
                .keyID(kid)
                .build(),
            claims.build(),
        ).also {
            it.sign(RSASSASigner(material.privateKey))
        }.serialize()
    }
}
