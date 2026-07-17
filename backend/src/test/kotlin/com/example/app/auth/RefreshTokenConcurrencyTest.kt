package com.example.app.auth

import com.example.app.support.AuthTestData
import com.example.app.support.FakeEmailSender
import com.example.app.support.PostgresIntegrationTest
import com.example.app.support.TestAuthRateLimiter
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.post
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.Executors

@PostgresIntegrationTest
class RefreshTokenConcurrencyTest {
    @Autowired lateinit var mockMvc: MockMvc
    @Autowired lateinit var fakeEmailSender: FakeEmailSender
    @Autowired lateinit var rateLimiter: TestAuthRateLimiter
    private val mapper = jacksonObjectMapper()

    @BeforeEach
    fun reset() {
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
        return mapper.readTree(response.contentAsString)["refreshToken"].asText()
    }

    private fun refreshStatus(token: String): Int =
        mockMvc.post("/api/auth/refresh") {
            contentType = MediaType.APPLICATION_JSON
            content = mapper.writeValueAsString(mapOf("refreshToken" to token))
        }.andReturn().response.status
}
