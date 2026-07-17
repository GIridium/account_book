package com.example.app.auth

import com.example.app.model.AccountStatus
import com.example.app.model.AuthChallengeType
import com.example.app.repository.AuthChallengeRepository
import com.example.app.repository.UserRepository
import com.example.app.service.AuthAction
import com.example.app.support.FakeEmailSender
import com.example.app.support.PostgresIntegrationTest
import com.example.app.support.TestAuthRateLimiter
import org.hamcrest.Matchers.matchesPattern
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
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
class AuthRegistrationApiTest {
    @Autowired lateinit var mockMvc: MockMvc
    @Autowired lateinit var users: UserRepository
    @Autowired lateinit var challenges: AuthChallengeRepository
    @Autowired lateinit var emailSender: FakeEmailSender
    @Autowired lateinit var rateLimiter: TestAuthRateLimiter

    @BeforeEach
    fun resetFakes() {
        emailSender.reset()
        rateLimiter.reset()
    }

    @AfterEach
    fun cleanup() {
        emailSender.reset()
        rateLimiter.reset()
    }

    @Test
    fun `register returns 201 pending user and sends six digit code`() {
        val suffix = UUID.randomUUID().toString().replace("-", "")
        val email = "$suffix@example.com"

        mockMvc.post("/api/auth/register") {
            contentType = MediaType.APPLICATION_JSON
            content = registerJson(" Alice-$suffix ", " $email ", "strong passphrase", " Alice ")
        }.andExpect {
            status { isCreated() }
            jsonPath("$.username") { value("Alice-$suffix") }
            jsonPath("$.email") { value(email) }
            jsonPath("$.nickname") { value("Alice") }
            jsonPath("$.accountStatus") { value("PENDING_VERIFICATION") }
        }

        val user = users.findByEmailNormalized(email)
        assertNotNull(user)
        assertEquals(AccountStatus.PENDING_VERIFICATION, user!!.accountStatus)
        assertEquals(2, rateLimiter.checks.size)
        assertEquals(listOf(AuthAction.REGISTER, AuthAction.SEND_VERIFICATION), rateLimiter.checks.map { it.action })
        assertEquals(1, emailSender.messages.size)
        val sent = emailSender.messages.single()
        assertEquals(email, sent.email)
        org.junit.jupiter.api.Assertions.assertTrue(sent.code.matches(Regex("\\d{6}")))

        val challenge = challenges.findAllByUser_IdAndTypeAndConsumedAtIsNull(
            user.id!!,
            AuthChallengeType.EMAIL_VERIFICATION,
        ).single()
        assertEquals(32, challenge.codeMac.size)
        assertFalse(challenge.codeMac.contentEquals(sent.code.toByteArray()))
    }

    @Test
    fun `database conflict returns generic 409 without field disclosure`() {
        val suffix = UUID.randomUUID().toString().replace("-", "")
        val email = "$suffix@example.com"
        val first = registerJson("Alice-$suffix", email, "strong passphrase", null)
        mockMvc.post("/api/auth/register") {
            contentType = MediaType.APPLICATION_JSON
            content = first
        }.andExpect { status { isCreated() } }

        mockMvc.post("/api/auth/register") {
            contentType = MediaType.APPLICATION_JSON
            content = registerJson("ALICE-$suffix", "other-$email", "strong passphrase", null)
        }.andExpect {
            status { isConflict() }
            jsonPath("$.code") { value("AUTH_IDENTIFIER_CONFLICT") }
            jsonPath("$.message") { value("Unable to create account with the supplied details") }
            jsonPath("$.message") { value(org.hamcrest.Matchers.not(matchesPattern("(?i).*username.*|.*email.*"))) }
        }
    }

    @Test
    fun `mail failure returns 503 while pending user and challenge remain`() {
        val suffix = UUID.randomUUID().toString().replace("-", "")
        val email = "$suffix@example.com"
        emailSender.failVerification = true

        mockMvc.post("/api/auth/register") {
            contentType = MediaType.APPLICATION_JSON
            content = registerJson("alice-$suffix", email, "strong passphrase", null)
        }.andExpect {
            status { isServiceUnavailable() }
            jsonPath("$.code") { value("EMAIL_DELIVERY_UNAVAILABLE") }
        }

        val user = users.findByEmailNormalized(email)
        assertNotNull(user)
        assertEquals(
            1,
            challenges.findAllByUser_IdAndTypeAndConsumedAtIsNull(
                user!!.id!!,
                AuthChallengeType.EMAIL_VERIFICATION,
            ).size,
        )
    }

    @Test
    fun `limited registration performs no persistence challenge or mail work`() {
        val suffix = UUID.randomUUID().toString().replace("-", "")
        val email = "$suffix@example.com"
        rateLimiter.reject(AuthAction.REGISTER)

        mockMvc.post("/api/auth/register") {
            contentType = MediaType.APPLICATION_JSON
            content = registerJson("alice-$suffix", email, "strong passphrase", null)
        }.andExpect { status { isTooManyRequests() } }

        assertEquals(null, users.findByEmailNormalized(email))
        assertEquals(0, emailSender.messages.size)
        assertEquals(listOf(AuthAction.REGISTER), rateLimiter.checks.map { it.action })
    }

    @Test
    fun `concurrent normalized registrations yield one success and one generic conflict`() {
        val suffix = UUID.randomUUID().toString().replace("-", "")
        val email = "$suffix@example.com"
        val executor = Executors.newFixedThreadPool(2)
        try {
            val results = executor.invokeAll(
                listOf(
                    Callable { registerStatus("Alice-$suffix", email) },
                    Callable { registerStatus("ＡＬＩＣＥ-$suffix", "other-$email") },
                )
            ).map { it.get() }

            assertEquals(listOf(201, 409), results.sorted())
        } finally {
            executor.shutdownNow()
        }
    }

    private fun registerStatus(username: String, email: String): Int =
        mockMvc.post("/api/auth/register") {
            contentType = MediaType.APPLICATION_JSON
            content = registerJson(username, email, "strong passphrase", null)
        }.andReturn().response.status

    private fun registerJson(
        username: String,
        email: String,
        password: String,
        nickname: String?,
    ): String = """
        {
          "username": ${json(username)},
          "email": ${json(email)},
          "password": ${json(password)},
          "nickname": ${nickname?.let(::json) ?: "null"}
        }
    """.trimIndent()

    private fun json(value: String) = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
}
