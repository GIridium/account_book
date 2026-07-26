package com.example.app.auth

import com.example.app.model.AccountStatus
import com.example.app.model.UserEntity
import com.example.app.repository.AuthSessionRepository
import com.example.app.repository.UserRepository
import com.example.app.security.PasswordHasher
import com.example.app.service.AuthAction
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
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.util.UUID

@PostgresIntegrationTest
@Transactional
class AuthLoginApiTest {
    @Autowired lateinit var mockMvc: MockMvc
    @Autowired lateinit var fakeEmailSender: FakeEmailSender
    @Autowired lateinit var rateLimiter: TestAuthRateLimiter
    @Autowired lateinit var users: UserRepository
    @Autowired lateinit var sessions: AuthSessionRepository
    @Autowired lateinit var passwordHasher: PasswordHasher

    private val mapper = jacksonObjectMapper()
    private lateinit var data: AuthTestData

    @BeforeEach
    fun reset() {
        fakeEmailSender.reset()
        rateLimiter.reset()
        data = AuthTestData(mockMvc, fakeEmailSender)
    }

    @Test
    fun `active user logs in by normalized username and email`() {
        val active = activate()
        rateLimiter.reset()
        login("  ${active.username.uppercase()}  ", "strong passphrase", "device-a").andExpect {
            status { isOk() }
            jsonPath("$.user.accountStatus") { value("ACTIVE") }
        }
        login("  ${active.email.uppercase()}  ", "strong passphrase", "device-b").andExpect {
            status { isOk() }
        }
        assertEquals(
            listOf(AuthAction.LOGIN, AuthAction.LOGIN),
            rateLimiter.checks.map { it.action },
        )
    }

    @Test
    fun `wrong password unknown pending disabled and legacy users share one 401`() {
        val active = activate()
        val pending = data.register()
        val disabled = createUser(AccountStatus.DISABLED)
        val legacy = createUser(AccountStatus.LEGACY, email = null)
        val bodies = listOf(
            login(active.email, "wrong password", "wrong"),
            login("unknown-${UUID.randomUUID()}@example.com", "wrong password", "unknown"),
            login(pending.email, "strong passphrase", "pending"),
            login(disabled.email!!, "strong passphrase", "disabled"),
            login(disabled.username, "strong passphrase", "disabled-user"),
            login(legacy.username, "strong passphrase", "legacy"),
        ).map {
            it.andExpect {
                status { isUnauthorized() }
                jsonPath("$.code") { value("AUTH_INVALID_CREDENTIALS") }
            }.andReturn().response.contentAsString
        }
        assertEquals(1, bodies.map { mapper.readTree(it)["message"].asText() }.toSet().size)
    }

    @Test
    fun `two devices create two independent sessions`() {
        val active = activate()
        val before = sessions.findAllByUser_Id(active.id).size
        login(active.email, "strong passphrase", "device-a").andExpect { status { isOk() } }
        login(active.email, "strong passphrase", "device-b").andExpect { status { isOk() } }
        val after = sessions.findAllByUser_Id(active.id)
        assertEquals(before + 2, after.size)
        assertEquals(2, after.takeLast(2).map { it.deviceIdHash.toList() }.toSet().size)
    }

    @Test
    fun `me returns current user from JWT sub`() {
        val active = activate()
        val response = login(active.email, "strong passphrase", "me-device")
            .andExpect { status { isOk() } }
            .andReturn().response.contentAsString
        val token = mapper.readTree(response)["accessToken"].asText()

        mockMvc.get("/api/auth/me") {
            header("Authorization", "Bearer $token")
        }.andExpect {
            status { isOk() }
            jsonPath("$.id") { value(active.id.toString()) }
            jsonPath("$.email") { value(active.email) }
        }
    }

    @Test
    fun `login checks limit before user lookup and argon2 verification`() {
        val email = "limited-${UUID.randomUUID()}@example.com"
        rateLimiter.reject(AuthAction.LOGIN)
        login(email, "strong passphrase", "limited").andExpect {
            status { isTooManyRequests() }
        }
        assertEquals(listOf(AuthAction.LOGIN), rateLimiter.checks.map { it.action })
    }

    private fun activate(): ActiveUser {
        val registered = data.register()
        val verification = mockMvc.post("/api/auth/verify-email") {
            contentType = MediaType.APPLICATION_JSON
            content = """
                {
                  "email":"${registered.email}",
                  "code":"${registered.code}",
                  "deviceId":"initial-device-${UUID.randomUUID()}",
                  "deviceName":"Initial"
                }
            """.trimIndent()
        }.andReturn()
        require(verification.response.status == 200)
        val user = users.findByEmailNormalized(registered.email)!!
        return ActiveUser(user.id!!, user.username, registered.email)
    }

    private fun createUser(status: AccountStatus, email: String? = "state-${UUID.randomUUID()}@example.com"): UserEntity {
        val suffix = UUID.randomUUID().toString().replace("-", "")
        val now = Instant.now()
        return users.saveAndFlush(
            UserEntity(
                username = "state-$suffix",
                usernameNormalized = "state-$suffix",
                email = email,
                emailNormalized = email,
                passwordHash = passwordHasher.hash("strong passphrase"),
                accountStatus = status,
                emailVerifiedAt = if (status == AccountStatus.ACTIVE) now else null,
                passwordChangedAt = now,
                createdAt = now,
                updatedAt = now,
            )
        )
    }

    private fun login(identifier: String, password: String, deviceId: String) =
        mockMvc.post("/api/auth/login") {
            contentType = MediaType.APPLICATION_JSON
            content = """
                {
                  "identifier":${mapper.writeValueAsString(identifier)},
                  "password":${mapper.writeValueAsString(password)},
                  "deviceId":${mapper.writeValueAsString(deviceId)},
                  "deviceName":"Test Device"
                }
            """.trimIndent()
        }

    private data class ActiveUser(val id: Long, val username: String, val email: String)
}
