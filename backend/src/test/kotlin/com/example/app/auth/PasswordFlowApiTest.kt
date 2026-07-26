package com.example.app.auth

import com.example.app.model.SessionRevokeReason
import com.example.app.repository.AuthChallengeRepository
import com.example.app.repository.AuthSessionRepository
import com.example.app.repository.UserRepository
import com.example.app.service.AuthAction
import com.example.app.support.AuthTestData
import com.example.app.support.FakeEmailSender
import com.example.app.support.PostgresIntegrationTest
import com.example.app.support.TestAuthRateLimiter
import com.example.app.support.TestAuthMailTaskDispatcher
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
import org.springframework.test.web.servlet.post
import org.springframework.transaction.support.TransactionTemplate
import java.util.UUID

@PostgresIntegrationTest
class PasswordFlowApiTest {
    @Autowired lateinit var mockMvc: MockMvc
    @Autowired lateinit var fakeEmailSender: FakeEmailSender
    @Autowired lateinit var rateLimiter: TestAuthRateLimiter
    @Autowired lateinit var users: UserRepository
    @Autowired lateinit var sessions: AuthSessionRepository
    @Autowired lateinit var challenges: AuthChallengeRepository
    @Autowired lateinit var mailTaskDispatcher: TestAuthMailTaskDispatcher
    @Autowired lateinit var jdbc: JdbcTemplate
    @Autowired lateinit var transactionTemplate: TransactionTemplate
    private val mapper = jacksonObjectMapper()
    private val usersToDelete = mutableSetOf<Long>()

    @BeforeEach
    fun reset() {
        fakeEmailSender.reset()
        rateLimiter.reset()
        mailTaskDispatcher.reset()
    }

    @AfterEach
    fun cleanup() {
        mailTaskDispatcher.reset()
        try {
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
        } finally {
            usersToDelete.clear()
            fakeEmailSender.reset()
            rateLimiter.reset()
            mailTaskDispatcher.reset()
        }
    }

    @Test
    fun `change password verifies current password and creates a new current-device session`() {
        val active = activeSession()
        val oldSessionId = UUID.fromString(active.json["sessionId"].asText())

        val changed = mockMvc.post("/api/auth/change-password") {
            header("Authorization", "Bearer ${active.json["accessToken"].asText()}")
            contentType = MediaType.APPLICATION_JSON
            content = """{"currentPassword":"strong passphrase","newPassword":"new strong passphrase"}"""
        }.andExpect {
            status { isOk() }
            jsonPath("$.refreshToken") { exists() }
        }.andReturn().response
        val newSessionId = UUID.fromString(mapper.readTree(changed.contentAsString)["sessionId"].asText())

        assertEquals(SessionRevokeReason.PASSWORD_CHANGED, sessions.findById(oldSessionId).orElseThrow().revokeReason)
        assertTrue(newSessionId != oldSessionId)
        login(active.email, "strong passphrase").andExpect { status { isUnauthorized() } }
        login(active.email, "new strong passphrase").andExpect { status { isOk() } }
    }

    @Test
    fun `forgot password always returns same 202 for missing user and mail failure`() {
        val missing = forgot("missing-${UUID.randomUUID()}@example.com")
            .andExpect { status { isAccepted() } }
            .andReturn().response.contentAsString
        mailTaskDispatcher.runAll()
        val active = activeSession()
        rateLimiter.reset()
        fakeEmailSender.failPasswordReset = true
        val failed = forgot(active.email)
            .andExpect { status { isAccepted() } }
            .andReturn().response.contentAsString
        mailTaskDispatcher.runAll()
        assertEquals(missing, failed)
    }

    @Test
    fun `forgot password queue rejection is generic for existing and missing accounts`() {
        val active = activeSession()
        rateLimiter.reset()
        mailTaskDispatcher.reject()

        val existing = forgot(active.email).andExpect {
            status { isServiceUnavailable() }
            jsonPath("$.status") { value(503) }
            jsonPath("$.code") { value("AUTH_ASYNC_UNAVAILABLE") }
            jsonPath("$.error") { value("Service Unavailable") }
            jsonPath("$.message") {
                value("Unable to accept the request at this time. Please try again later.")
            }
            jsonPath("$.fieldErrors.length()") { value(0) }
        }.andReturn().response.contentAsString
        val missing = forgot("missing-${UUID.randomUUID()}@example.com").andExpect {
            status { isServiceUnavailable() }
            jsonPath("$.status") { value(503) }
            jsonPath("$.code") { value("AUTH_ASYNC_UNAVAILABLE") }
            jsonPath("$.error") { value("Service Unavailable") }
            jsonPath("$.message") {
                value("Unable to accept the request at this time. Please try again later.")
            }
            jsonPath("$.fieldErrors.length()") { value(0) }
        }.andReturn().response.contentAsString

        val existingJson = mapper.readTree(existing)
        val missingJson = mapper.readTree(missing)
        listOf("status", "code", "error", "message", "fieldErrors").forEach { field ->
            assertEquals(existingJson[field], missingJson[field], "Mismatch in $field")
        }
    }

    @Test
    fun `reset consumes challenge revokes all sessions and does not return tokens`() {
        val active = activeSession()
        rateLimiter.reset()
        forgot(active.email).andExpect { status { isAccepted() } }
        mailTaskDispatcher.runAll()
        val code = fakeEmailSender.messages.last().code
        rateLimiter.reset()

        mockMvc.post("/api/auth/reset-password") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"email":"${active.email}","code":"$code","newPassword":"replacement passphrase"}"""
        }.andExpect {
            status { isNoContent() }
            content { string("") }
        }

        assertTrue(sessions.findAllByUser_Id(active.userId).all {
            it.revokeReason == SessionRevokeReason.PASSWORD_RESET
        })
        login(active.email, "strong passphrase").andExpect { status { isUnauthorized() } }
        login(active.email, "replacement passphrase").andExpect { status { isOk() } }
    }

    @Test
    fun `forgot and reset apply limits before challenge mail and hmac work`() {
        val active = activeSession()
        val before = fakeEmailSender.messages.size
        rateLimiter.reset()
        rateLimiter.reject(AuthAction.FORGOT_PASSWORD)
        forgot(active.email).andExpect { status { isTooManyRequests() } }
        assertEquals(before, fakeEmailSender.messages.size)

        rateLimiter.reset()
        forgot(active.email).andExpect { status { isAccepted() } }
        mailTaskDispatcher.runAll()
        val user = users.findByEmailNormalized(active.email)!!
        val attemptBefore = challenges.findAllByUser_IdAndTypeAndConsumedAtIsNull(
            user.id!!,
            com.example.app.model.AuthChallengeType.PASSWORD_RESET,
        ).single().attemptCount
        rateLimiter.reset()
        rateLimiter.reject(AuthAction.VERIFY_CHALLENGE)
        mockMvc.post("/api/auth/reset-password") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"email":"${active.email}","code":"000000","newPassword":"replacement passphrase"}"""
        }.andExpect { status { isTooManyRequests() } }
        val attemptAfter = challenges.findAllByUser_IdAndTypeAndConsumedAtIsNull(
            user.id!!,
            com.example.app.model.AuthChallengeType.PASSWORD_RESET,
        ).single().attemptCount
        assertEquals(attemptBefore, attemptAfter)
    }

    private fun activeSession(): Active {
        val registered = AuthTestData(mockMvc, fakeEmailSender).register()
        val userId = requireNotNull(users.findByEmailNormalized(registered.email)?.id)
        usersToDelete += userId
        val response = mockMvc.post("/api/auth/verify-email") {
            contentType = MediaType.APPLICATION_JSON
            content = """
                {"email":"${registered.email}","code":"${registered.code}",
                 "deviceId":"password-${UUID.randomUUID()}","deviceName":"Password"}
            """.trimIndent()
        }.andReturn().response
        require(response.status == 200)
        val json = mapper.readTree(response.contentAsString)
        return Active(userId, registered.email, json)
    }

    private fun forgot(email: String) =
        mockMvc.post("/api/auth/forgot-password") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"email":"$email"}"""
        }

    private fun login(email: String, password: String) =
        mockMvc.post("/api/auth/login") {
            contentType = MediaType.APPLICATION_JSON
            content = """
                {"identifier":"$email","password":"$password",
                 "deviceId":"login-${UUID.randomUUID()}","deviceName":"Login"}
            """.trimIndent()
        }

    private data class Active(val userId: Long, val email: String, val json: JsonNode)
}
