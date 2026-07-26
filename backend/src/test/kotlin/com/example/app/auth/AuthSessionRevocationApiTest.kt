package com.example.app.auth

import com.example.app.model.RefreshTokenStatus
import com.example.app.model.SessionRevokeReason
import com.example.app.repository.AuthSessionRepository
import com.example.app.repository.RefreshTokenRepository
import com.example.app.support.AuthTestData
import com.example.app.support.FakeEmailSender
import com.example.app.support.PostgresIntegrationTest
import com.example.app.support.TestAuthRateLimiter
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

@PostgresIntegrationTest
@Transactional
class AuthSessionRevocationApiTest {
    @Autowired lateinit var mockMvc: MockMvc
    @Autowired lateinit var fakeEmailSender: FakeEmailSender
    @Autowired lateinit var rateLimiter: TestAuthRateLimiter
    @Autowired lateinit var sessions: AuthSessionRepository
    @Autowired lateinit var tokens: RefreshTokenRepository
    private val mapper = jacksonObjectMapper()

    @BeforeEach
    fun reset() {
        fakeEmailSender.reset()
        rateLimiter.reset()
    }

    @Test
    fun `logout revokes only current session and active refresh token`() {
        val first = activeSession()
        val second = login(first.email, "second-${UUID.randomUUID()}")

        mockMvc.post("/api/auth/logout") {
            header("Authorization", "Bearer ${first.json["accessToken"].asText()}")
        }.andExpect { status { isNoContent() } }

        val firstSession = sessions.findById(UUID.fromString(first.json["sessionId"].asText())).orElseThrow()
        val secondSession = sessions.findById(UUID.fromString(second["sessionId"].asText())).orElseThrow()
        assertEquals(SessionRevokeReason.LOGOUT, firstSession.revokeReason)
        assertNotNull(firstSession.revokedAt)
        assertEquals(null, secondSession.revokedAt)
        assertEquals(
            RefreshTokenStatus.REVOKED,
            tokens.findFirstBySession_IdAndStatus(firstSession.id, RefreshTokenStatus.REVOKED)?.status,
        )
    }

    @Test
    fun `logout all revokes every user session`() {
        val first = activeSession()
        login(first.email, "second-${UUID.randomUUID()}")

        mockMvc.post("/api/auth/logout-all") {
            header("Authorization", "Bearer ${first.json["accessToken"].asText()}")
        }.andExpect { status { isNoContent() } }

        assertEquals(
            setOf(SessionRevokeReason.LOGOUT_ALL),
            sessions.findAllByUser_Id(first.userId).map { it.revokeReason }.toSet(),
        )
    }

    @Test
    fun `old access token remains cryptographically valid after logout until expiry`() {
        val active = activeSession()
        val access = active.json["accessToken"].asText()
        mockMvc.post("/api/auth/logout") {
            header("Authorization", "Bearer $access")
        }.andExpect { status { isNoContent() } }

        mockMvc.get("/api/auth/me") {
            header("Authorization", "Bearer $access")
        }.andExpect {
            status { isOk() }
            jsonPath("$.id") { value(active.userId.toString()) }
        }
    }

    private fun activeSession(): ActiveSession {
        val registered = AuthTestData(mockMvc, fakeEmailSender).register()
        val response = mockMvc.post("/api/auth/verify-email") {
            contentType = MediaType.APPLICATION_JSON
            content = """
                {"email":"${registered.email}","code":"${registered.code}",
                 "deviceId":"initial-${UUID.randomUUID()}","deviceName":"Initial"}
            """.trimIndent()
        }.andReturn().response
        require(response.status == 200)
        val json = mapper.readTree(response.contentAsString)
        return ActiveSession(json["user"]["id"].asLong(), registered.email, json)
    }

    private fun login(email: String, device: String): JsonNode {
        val response = mockMvc.post("/api/auth/login") {
            contentType = MediaType.APPLICATION_JSON
            content = """
                {"identifier":"$email","password":"strong passphrase",
                 "deviceId":"$device","deviceName":"Second"}
            """.trimIndent()
        }.andReturn().response
        require(response.status == 200)
        return mapper.readTree(response.contentAsString)
    }

    private data class ActiveSession(val userId: Long, val email: String, val json: JsonNode)
}
