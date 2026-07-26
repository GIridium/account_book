package com.example.app.auth

import com.example.app.support.AuthTestData
import com.example.app.support.FakeEmailSender
import com.example.app.support.PostgresIntegrationTest
import com.example.app.support.TestAuthRateLimiter
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.post
import org.springframework.transaction.support.TransactionTemplate
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.Executors

@PostgresIntegrationTest
class RefreshTokenConcurrencyTest {
    @Autowired lateinit var mockMvc: MockMvc
    @Autowired lateinit var fakeEmailSender: FakeEmailSender
    @Autowired lateinit var rateLimiter: TestAuthRateLimiter
    @Autowired lateinit var jdbc: JdbcTemplate
    @Autowired lateinit var transactionTemplate: TransactionTemplate
    private val mapper = jacksonObjectMapper()
    private val usersToDelete = mutableSetOf<Long>()

    @BeforeEach
    fun reset() {
        fakeEmailSender.reset()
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
        fakeEmailSender.reset()
        rateLimiter.reset()
    }

    @Test
    fun `two concurrent refreshes of one token have only one success`() {
        val token = issueToken()
        rateLimiter.reset()
        val executor = Executors.newFixedThreadPool(2)
        try {
            val statuses = executor.invokeAll(
                listOf(
                    Callable { refreshStatus(token) },
                    Callable { refreshStatus(token) },
                )
            ).map { it.get() }.sorted()
            assertEquals(listOf(200, 401), statuses)
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun `lost successful response followed by retry safely requires login`() {
        val token = issueToken()
        refreshStatus(token).also { assertEquals(200, it) }
        assertEquals(401, refreshStatus(token))
    }

    private fun issueToken(): String {
        val registered = AuthTestData(mockMvc, fakeEmailSender).register()
        val response = mockMvc.post("/api/auth/verify-email") {
            contentType = MediaType.APPLICATION_JSON
            content = """
                {
                  "email":"${registered.email}",
                  "code":"${registered.code}",
                  "deviceId":"concurrent-${UUID.randomUUID()}",
                  "deviceName":"Concurrent"
                }
            """.trimIndent()
        }.andReturn().response
        require(response.status == 200)
        val json = mapper.readTree(response.contentAsString)
        usersToDelete += json["user"]["id"].asLong()
        return json["refreshToken"].asText()
    }

    private fun refreshStatus(token: String): Int =
        mockMvc.post("/api/auth/refresh") {
            contentType = MediaType.APPLICATION_JSON
            content = mapper.writeValueAsString(mapOf("refreshToken" to token))
        }.andReturn().response.status
}
