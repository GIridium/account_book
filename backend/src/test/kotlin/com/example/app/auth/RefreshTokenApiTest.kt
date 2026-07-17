package com.example.app.auth

import com.example.app.model.RefreshTokenStatus
import com.example.app.repository.AuthSessionRepository
import com.example.app.repository.RefreshTokenRepository
import com.example.app.service.AuthAction
import com.example.app.support.AuthTestData
import com.example.app.support.FakeEmailSender
import com.example.app.support.PostgresIntegrationTest
import com.example.app.support.TestAuthRateLimiter
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.post
import java.security.MessageDigest
import java.util.UUID

@PostgresIntegrationTest
class RefreshTokenApiTest {
    @Autowired lateinit var mockMvc: MockMvc
    @Autowired lateinit var fakeEmailSender: FakeEmailSender
    @Autowired lateinit var rateLimiter: TestAuthRateLimiter
    @Autowired lateinit var refreshTokens: RefreshTokenRepository
    @Autowired lateinit var sessions: AuthSessionRepository

    private val mapper = jacksonObjectMapper()

    @BeforeEach
    fun reset() {
        fakeEmailSender.reset()
        rateLimiter.reset()
    }

    @Test
    fun `refresh token database row stores only secret sha256`() {
        val issued = issueToken()
        val parsed = parse(issued.refreshToken)
        val row = refreshTokens.findById(parsed.first).orElseThrow()

        assertArrayEquals(
            MessageDigest.getInstance("SHA-256").digest(parsed.second.toByteArray(Charsets.US_ASCII)),
            row.secretHash,
        )
        assertEquals(32, row.secretHash.size)
    }

    @Test
    fun `refresh rotates active token and links predecessor to successor`() {
        val issued = issueToken()
        val oldId = parse(issued.refreshToken).first

        val response = refresh(issued.refreshToken).andExpect {
            status { isOk() }
            jsonPath("$.refreshToken") { exists() }
            jsonPath("$.accessTokenExpiresInSeconds") { value(900) }
        }.andReturn().response.contentAsString
        val replacementRaw = mapper.readTree(response)["refreshToken"].asText()
        val replacementId = parse(replacementRaw).first
        val old = refreshTokens.findById(oldId).orElseThrow()
        val replacement = refreshTokens.findById(replacementId).orElseThrow()

        assertEquals(RefreshTokenStatus.USED, old.status)
        assertNotNull(old.usedAt)
        assertEquals(replacementId, old.replacedBy?.id)
        assertEquals(RefreshTokenStatus.ACTIVE, replacement.status)
        assertEquals(old.session.id, replacement.session.id)
    }

    @Test
    fun `correct used token revokes current session and active successor`() {
        val issued = issueToken()
        refresh(issued.refreshToken).andExpect { status { isOk() } }
        refresh(issued.refreshToken).andExpect {
            status { isUnauthorized() }
            jsonPath("$.code") { value("AUTH_REAUTHENTICATION_REQUIRED") }
        }

        val session = sessions.findById(issued.sessionId).orElseThrow()
        assertNotNull(session.revokedAt)
        assertEquals(
            RefreshTokenStatus.REVOKED,
            refreshTokens.findFirstBySession_IdAndStatus(
                issued.sessionId,
                RefreshTokenStatus.REVOKED,
            )?.status,
        )
    }

    @Test
    fun `wrong secret for known token id does not revoke session`() {
        val issued = issueToken()
        val id = parse(issued.refreshToken).first
        refresh("rt_$id.${"A".repeat(43)}").andExpect {
            status { isUnauthorized() }
            jsonPath("$.code") { value("AUTH_REAUTHENTICATION_REQUIRED") }
        }

        assertNull(sessions.findById(issued.sessionId).orElseThrow().revokedAt)
        assertEquals(RefreshTokenStatus.ACTIVE, refreshTokens.findById(id).orElseThrow().status)
    }

    @Test
    fun `refresh checks session and ip limits before secret verification or rotation`() {
        val issued = issueToken()
        val id = parse(issued.refreshToken).first
        rateLimiter.reject(AuthAction.REFRESH)

        refresh(issued.refreshToken).andExpect { status { isTooManyRequests() } }

        assertEquals(RefreshTokenStatus.ACTIVE, refreshTokens.findById(id).orElseThrow().status)
        assertEquals(listOf(AuthAction.REFRESH), rateLimiter.checks.map { it.action })
    }

    private fun issueToken(): Issued {
        val registered = AuthTestData(mockMvc, fakeEmailSender).register()
        val response = mockMvc.post("/api/auth/verify-email") {
            contentType = MediaType.APPLICATION_JSON
            content = """
                {
                  "email":"${registered.email}",
                  "code":"${registered.code}",
                  "deviceId":"refresh-device-${UUID.randomUUID()}",
                  "deviceName":"Refresh Test"
                }
            """.trimIndent()
        }.andReturn()
        require(response.response.status == 200)
        val json = mapper.readTree(response.response.contentAsString)
        rateLimiter.reset()
        return Issued(
            refreshToken = json["refreshToken"].asText(),
            sessionId = UUID.fromString(json["sessionId"].asText()),
        )
    }

    private fun refresh(token: String) =
        mockMvc.post("/api/auth/refresh") {
            contentType = MediaType.APPLICATION_JSON
            content = mapper.writeValueAsString(mapOf("refreshToken" to token))
        }

    private fun parse(token: String): Pair<UUID, String> {
        val parts = token.removePrefix("rt_").split('.', limit = 2)
        return UUID.fromString(parts[0]) to parts[1]
    }

    private data class Issued(val refreshToken: String, val sessionId: UUID)
}
