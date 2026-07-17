package com.example.app.auth

import com.example.app.repository.AuthSessionRepository
import com.example.app.repository.RefreshTokenRepository
import com.example.app.repository.UserRepository
import com.example.app.service.AuthRateLimiter
import com.example.app.service.PostgresAuthRateLimiter
import com.example.app.support.AuthTestData
import com.example.app.support.FakeEmailSender
import com.example.app.support.PostgresIntegrationTest
import com.example.app.support.TestAuthRateLimiter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.Mockito.clearInvocations
import org.mockito.Mockito.verifyNoInteractions
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.mock.mockito.SpyBean
import org.springframework.context.ApplicationContext
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping

@PostgresIntegrationTest
class AuthenticationAcceptanceTest {
    @Autowired lateinit var mockMvc: MockMvc
    @Autowired lateinit var fakeEmailSender: FakeEmailSender
    @Autowired lateinit var context: ApplicationContext
    @Autowired lateinit var selectedRateLimiter: AuthRateLimiter
    @Autowired lateinit var mappings: RequestMappingHandlerMapping

    @SpyBean lateinit var users: UserRepository
    @SpyBean lateinit var sessions: AuthSessionRepository
    @SpyBean lateinit var refreshTokens: RefreshTokenRepository

    @Test
    fun `all eleven approved authentication endpoints are mapped`() {
        val actual = mappings.handlerMethods.keys.flatMap { info ->
            info.pathPatternsCondition?.patterns?.map { it.patternString }.orEmpty()
        }.filter { it.startsWith("/api/auth/") }.toSet()

        assertEquals(
            setOf(
                "/api/auth/register",
                "/api/auth/verify-email",
                "/api/auth/resend-verification",
                "/api/auth/login",
                "/api/auth/refresh",
                "/api/auth/logout",
                "/api/auth/logout-all",
                "/api/auth/forgot-password",
                "/api/auth/reset-password",
                "/api/auth/change-password",
                "/api/auth/me",
            ),
            actual,
        )
    }

    @Test
    fun `test rate limiter is explicit while real production bean remains available`() {
        val beans = context.getBeansOfType(AuthRateLimiter::class.java).values
        assertTrue(selectedRateLimiter is TestAuthRateLimiter)
        assertEquals(1, beans.count { it is TestAuthRateLimiter })
        assertEquals(1, beans.count { it is PostgresAuthRateLimiter })
    }

    @Test
    fun `ordinary authenticated transaction request does not query authentication state`() {
        val active = AuthTestData(mockMvc, fakeEmailSender).activeSession()
        clearInvocations(users, sessions, refreshTokens)

        mockMvc.get("/api/transactions") {
            header("Authorization", "Bearer ${active.accessToken}")
        }.andExpect { status { isOk() } }

        verifyNoInteractions(users, sessions, refreshTokens)
    }
}
