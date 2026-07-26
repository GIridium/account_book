package com.example.app.auth

import com.example.app.model.RefreshTokenStatus
import com.example.app.model.SessionRevokeReason
import com.example.app.repository.AuthSessionRepository
import com.example.app.repository.RefreshTokenRepository
import com.example.app.support.FakeEmailSender
import com.example.app.support.PostgresIntegrationTest
import com.example.app.support.TestAuthRateLimiter
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.transaction.support.TransactionTemplate
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@PostgresIntegrationTest
class AuthSessionLimitIntegrationTest {
    @Autowired lateinit var mockMvc: MockMvc
    @Autowired lateinit var emailSender: FakeEmailSender
    @Autowired lateinit var rateLimiter: TestAuthRateLimiter
    @Autowired lateinit var sessions: AuthSessionRepository
    @Autowired lateinit var refreshTokens: RefreshTokenRepository
    @Autowired lateinit var jdbc: JdbcTemplate
    @Autowired lateinit var transactionTemplate: TransactionTemplate

    private val mapper = jacksonObjectMapper()
    private val usersToDelete = mutableSetOf<Long>()

    @BeforeEach
    fun reset() {
        emailSender.reset()
        rateLimiter.reset()
    }

    @AfterEach
    fun cleanup() {
        transactionTemplate.executeWithoutResult {
            usersToDelete.forEach { userId ->
                jdbc.update(
                    "DELETE FROM refresh_tokens WHERE session_id IN (SELECT id FROM auth_sessions WHERE user_id = ?)",
                    userId,
                )
                jdbc.update("DELETE FROM auth_sessions WHERE user_id = ?", userId)
                jdbc.update("DELETE FROM auth_challenges WHERE user_id = ?", userId)
                jdbc.update("DELETE FROM users WHERE id = ?", userId)
            }
        }
        usersToDelete.clear()
        emailSender.reset()
        rateLimiter.reset()
    }

    @Test
    fun `same device login replaces its old session and refresh while access remains stateless`() {
        val active = activate("same-device")
        val oldSessionId = UUID.fromString(active.json["sessionId"].asText())

        val replacement = login(active.email, "same-device")
        val oldSession = sessions.findById(oldSessionId).orElseThrow()
        assertEquals(1, activeSessions(active.userId).size)
        assertTrue(oldSession.revokedAt != null)
        assertEquals(SessionRevokeReason.LOGOUT, oldSession.revokeReason)
        assertEquals(
            RefreshTokenStatus.REVOKED,
            refreshTokens.findFirstBySession_IdAndStatus(
                oldSessionId,
                RefreshTokenStatus.REVOKED,
            )?.status,
        )
        assertEquals(401, refreshStatus(active.refreshToken))
        assertEquals(200, meStatus(active.accessToken))
        assertEquals(200, refreshStatus(replacement["refreshToken"].asText()))
    }

    @Test
    fun `sixth device evicts oldest and stable id breaks a complete timestamp tie`() {
        val active = activate("device-0")
        val issued = mutableListOf(active.json)
        repeat(4) { index -> issued.add(login(active.email, "device-${index + 1}")) }
        val tiedAt = Instant.parse("2026-07-24T00:00:00Z")
        transactionTemplate.executeWithoutResult {
            jdbc.update(
                "UPDATE auth_sessions SET last_used_at = ?, created_at = ? WHERE user_id = ? AND revoked_at IS NULL",
                Timestamp.from(tiedAt),
                Timestamp.from(tiedAt),
                active.userId,
            )
        }
        val expectedEvicted = activeSessions(active.userId).minBy { it.id.toString() }

        val replacement = login(active.email, "device-5")

        val after = sessions.findAllByUser_Id(active.userId)
        assertEquals(5, after.count { it.revokedAt == null && it.expiresAt.isAfter(Instant.now()) })
        val evictedSession = after.single { it.id == expectedEvicted.id }
        assertTrue(evictedSession.revokedAt != null)
        assertEquals(SessionRevokeReason.LOGOUT, evictedSession.revokeReason)
        assertEquals(
            RefreshTokenStatus.REVOKED,
            refreshTokens.findFirstBySession_IdAndStatus(
                evictedSession.id,
                RefreshTokenStatus.REVOKED,
            )?.status,
        )
        val evictedToken = issued.single {
            it["sessionId"].asText() == expectedEvicted.id.toString()
        }["refreshToken"].asText()
        assertEquals(401, refreshStatus(evictedToken))
        assertEquals(200, refreshStatus(replacement["refreshToken"].asText()))
    }

    @Test
    fun `concurrent sixth and seventh device logins commit with at most five active sessions`() {
        val active = activate("concurrent-0")
        repeat(4) { index -> login(active.email, "concurrent-${index + 1}") }
        rateLimiter.reset()
        val executor = Executors.newFixedThreadPool(2)
        val ready = CountDownLatch(2)
        val release = CountDownLatch(1)
        val futures = listOf("concurrent-5", "concurrent-6").map { deviceId ->
            executor.submit(Callable {
                ready.countDown()
                check(release.await(5, TimeUnit.SECONDS)) { "concurrent login release timed out" }
                loginStatus(active.email, deviceId)
            })
        }
        try {
            assertTrue(ready.await(5, TimeUnit.SECONDS), "concurrent login tasks did not become ready")
            release.countDown()
            val statuses = futures.map { it.get(15, TimeUnit.SECONDS) }
            assertEquals(listOf(200, 200), statuses.sorted())
            assertEquals(5, activeSessions(active.userId).size)
        } finally {
            release.countDown()
            futures.forEach { future ->
                if (!future.isDone) {
                    future.cancel(true)
                }
            }
            executor.shutdownNow()
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS), "login executor did not terminate")
        }
    }

    private fun activate(deviceId: String): ActiveSession {
        val suffix = UUID.randomUUID().toString().replace("-", "")
        val email = "$suffix@example.com"
        mockMvc.post("/api/auth/register") {
            contentType = MediaType.APPLICATION_JSON
            content = mapper.writeValueAsString(
                mapOf(
                    "username" to "limit-$suffix",
                    "email" to email,
                    "password" to "strong passphrase",
                )
            )
        }.andReturn().also { require(it.response.status == 201) }
        val code = emailSender.messages.last { it.email == email }.code
        val response = mockMvc.post("/api/auth/verify-email") {
            contentType = MediaType.APPLICATION_JSON
            content = mapper.writeValueAsString(
                mapOf(
                    "email" to email,
                    "code" to code,
                    "deviceId" to deviceId,
                    "deviceName" to "Session Limit Test",
                )
            )
        }.andReturn().response
        require(response.status == 200)
        val json = mapper.readTree(response.contentAsString)
        val userId = json["user"]["id"].asLong()
        usersToDelete += userId
        return ActiveSession(userId, email, json)
    }

    private fun login(email: String, deviceId: String): JsonNode {
        val response = loginRequest(email, deviceId).andReturn().response
        require(response.status == 200)
        return mapper.readTree(response.contentAsString)
    }

    private fun loginStatus(email: String, deviceId: String): Int =
        loginRequest(email, deviceId).andReturn().response.status

    private fun loginRequest(email: String, deviceId: String) =
        mockMvc.post("/api/auth/login") {
            contentType = MediaType.APPLICATION_JSON
            content = mapper.writeValueAsString(
                mapOf(
                    "identifier" to email,
                    "password" to "strong passphrase",
                    "deviceId" to deviceId,
                    "deviceName" to "Session Limit Test",
                )
            )
        }

    private fun refreshStatus(token: String): Int =
        mockMvc.post("/api/auth/refresh") {
            contentType = MediaType.APPLICATION_JSON
            content = mapper.writeValueAsString(mapOf("refreshToken" to token))
        }.andReturn().response.status

    private fun meStatus(token: String): Int =
        mockMvc.get("/api/auth/me") {
            header("Authorization", "Bearer $token")
        }.andReturn().response.status

    private fun activeSessions(userId: Long) =
        sessions.findAllByUser_Id(userId)
            .filter { it.revokedAt == null && it.expiresAt.isAfter(Instant.now()) }

    private data class ActiveSession(
        val userId: Long,
        val email: String,
        val json: JsonNode,
    ) {
        val accessToken: String get() = json["accessToken"].asText()
        val refreshToken: String get() = json["refreshToken"].asText()
    }
}
