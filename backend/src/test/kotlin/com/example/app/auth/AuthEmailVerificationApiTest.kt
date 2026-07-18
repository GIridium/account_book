package com.example.app.auth

import com.example.app.model.AccountStatus
import com.example.app.model.AuthChallengeType
import com.example.app.model.RefreshTokenStatus
import com.example.app.repository.AuthChallengeRepository
import com.example.app.repository.AuthSessionRepository
import com.example.app.repository.RefreshTokenRepository
import com.example.app.repository.UserRepository
import com.example.app.security.JwtTokenService
import com.example.app.service.AuthAction
import com.example.app.support.AuthTestData
import com.example.app.support.FakeEmailSender
import com.example.app.support.PostgresIntegrationTest
import com.example.app.support.TestAuthRateLimiter
import com.example.app.support.TestAuthMailTaskDispatcher
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.post

@PostgresIntegrationTest
class AuthEmailVerificationApiTest {
    @Autowired lateinit var mockMvc: MockMvc
    @Autowired lateinit var fakeEmailSender: FakeEmailSender
    @Autowired lateinit var rateLimiter: TestAuthRateLimiter
    @Autowired lateinit var users: UserRepository
    @Autowired lateinit var challenges: AuthChallengeRepository
    @Autowired lateinit var sessions: AuthSessionRepository
    @Autowired lateinit var refreshTokens: RefreshTokenRepository
    @Autowired lateinit var jwtTokenService: JwtTokenService
    @Autowired lateinit var mailTaskDispatcher: TestAuthMailTaskDispatcher

    private lateinit var data: AuthTestData

    @BeforeEach
    fun reset() {
        fakeEmailSender.reset()
        rateLimiter.reset()
        mailTaskDispatcher.reset()
        data = AuthTestData(mockMvc, fakeEmailSender)
    }

    @Test
    fun `verify email requires email code deviceId and deviceName`() {
        mockMvc.post("/api/auth/verify-email") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"email":"a@example.com","code":"123456"}"""
        }.andExpect {
            status { isBadRequest() }
            jsonPath("$.code") { value("VALIDATION_FAILED") }
        }
    }

    @Test
    fun `successful verification activates user and returns token response`() {
        val registered = data.register()

        val result = verify(registered.email, registered.code).andExpect {
            status { isOk() }
            jsonPath("$.tokenType") { value("Bearer") }
            jsonPath("$.accessTokenExpiresInSeconds") { value(900) }
            jsonPath("$.refreshTokenExpiresInSeconds") { value(2592000) }
            jsonPath("$.refreshToken") { exists() }
            jsonPath("$.sessionId") { exists() }
            jsonPath("$.user.accountStatus") { value("ACTIVE") }
        }.andReturn()

        val user = users.findByEmailNormalized(registered.email)!!
        assertEquals(AccountStatus.ACTIVE, user.accountStatus)
        assertNotNull(user.emailVerifiedAt)
        val accessToken = com.fasterxml.jackson.module.kotlin.jacksonObjectMapper()
            .readTree(result.response.contentAsString)["accessToken"].asText()
        assertEquals(user.id.toString(), jwtTokenService.decode(accessToken).subject)
    }

    @Test
    fun `successful verification creates exactly one active refresh token`() {
        val registered = data.register()
        verify(registered.email, registered.code).andExpect { status { isOk() } }

        val user = users.findByEmailNormalized(registered.email)!!
        val session = sessions.findAllByUser_Id(user.id!!).single()
        val tokens = refreshTokens.findAllBySession_IdOrderByCreatedAtAsc(session.id)
        assertEquals(1, tokens.size)
        assertEquals(RefreshTokenStatus.ACTIVE, tokens.single().status)
        assertEquals(32, session.deviceIdHash.size)
    }

    @Test
    fun `fifth failed code consumes remaining attempts`() {
        val registered = data.register()
        repeat(5) {
            verify(registered.email, "999999").andExpect {
                status { isBadRequest() }
                jsonPath("$.code") { value("AUTH_CHALLENGE_INVALID") }
            }
        }
        verify(registered.email, registered.code).andExpect {
            status { isBadRequest() }
            jsonPath("$.code") { value("AUTH_CHALLENGE_INVALID") }
        }
        val user = users.findByEmailNormalized(registered.email)!!
        assertEquals(
            5,
            challenges.findAllByUser_IdAndTypeAndConsumedAtIsNull(
                user.id!!,
                AuthChallengeType.EMAIL_VERIFICATION,
            ).single().attemptCount,
        )
    }

    @Test
    fun `used challenge cannot verify again`() {
        val registered = data.register()
        verify(registered.email, registered.code).andExpect { status { isOk() } }
        verify(registered.email, registered.code).andExpect {
            status { isBadRequest() }
            jsonPath("$.code") { value("AUTH_CHALLENGE_INVALID") }
        }
    }

    @Test
    fun `resend invalidates prior challenge and returns generic 202`() {
        val registered = data.register()
        val original = registered.code
        rateLimiter.reset()

        resend(registered.email).andExpect {
            status { isAccepted() }
            jsonPath("$.message") { value("If the account is eligible, we will send an email") }
        }
        mailTaskDispatcher.runAll()

        val replacement = fakeEmailSender.messages.last().code
        verify(registered.email, original).andExpect { status { isBadRequest() } }
        verify(registered.email, replacement).andExpect { status { isOk() } }
    }

    @Test
    fun `resend for unknown email and mail failure return same 202 body`() {
        val unknown = resend("unknown-${java.util.UUID.randomUUID()}@example.com")
            .andExpect { status { isAccepted() } }
            .andReturn().response.contentAsString
        mailTaskDispatcher.runAll()
        val registered = data.register()
        rateLimiter.reset()
        fakeEmailSender.failVerification = true
        val failure = resend(registered.email)
            .andExpect { status { isAccepted() } }
            .andReturn().response.contentAsString
        mailTaskDispatcher.runAll()
        assertEquals(unknown, failure)
    }

    @Test
    fun `verification applies ip limit before challenge hmac work`() {
        val registered = data.register()
        rateLimiter.reset()
        rateLimiter.reject(AuthAction.VERIFY_CHALLENGE)
        verify(registered.email, "999999").andExpect { status { isTooManyRequests() } }

        val user = users.findByEmailNormalized(registered.email)!!
        assertEquals(
            0,
            challenges.findAllByUser_IdAndTypeAndConsumedAtIsNull(
                user.id!!,
                AuthChallengeType.EMAIL_VERIFICATION,
            ).single().attemptCount,
        )
    }

    @Test
    fun `resend checks shared send bucket before challenge creation and mail`() {
        val registered = data.register()
        val before = fakeEmailSender.messages.size
        rateLimiter.reset()
        rateLimiter.reject(AuthAction.SEND_VERIFICATION)
        resend(registered.email).andExpect { status { isTooManyRequests() } }
        assertEquals(before, fakeEmailSender.messages.size)
    }

    private fun verify(email: String, code: String) =
        mockMvc.post("/api/auth/verify-email") {
            contentType = MediaType.APPLICATION_JSON
            content = """
                {
                  "email": "$email",
                  "code": "$code",
                  "deviceId": "device-${java.util.UUID.randomUUID()}",
                  "deviceName": " Pixel 9 "
                }
            """.trimIndent()
        }

    private fun resend(email: String) =
        mockMvc.post("/api/auth/resend-verification") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"email":"$email"}"""
        }
}
