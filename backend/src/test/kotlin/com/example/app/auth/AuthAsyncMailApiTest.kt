package com.example.app.auth

import com.example.app.support.PostgresIntegrationTest
import com.example.app.support.AuthTestData
import com.example.app.support.FakeEmailSender
import com.example.app.support.TestAuthMailTaskDispatcher
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.example.app.model.AuthChallengeType
import com.example.app.repository.AuthChallengeRepository
import com.example.app.repository.UserRepository
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.post
import java.util.UUID

@PostgresIntegrationTest
class AuthAsyncMailApiTest {
    @Autowired lateinit var mockMvc: MockMvc
    @Autowired lateinit var fakeEmailSender: FakeEmailSender
    @Autowired lateinit var dispatcher: TestAuthMailTaskDispatcher
    @Autowired lateinit var users: UserRepository
    @Autowired lateinit var challenges: AuthChallengeRepository
    private val mapper = jacksonObjectMapper()

    @BeforeEach
    fun reset() {
        fakeEmailSender.reset()
        dispatcher.reset()
    }

    @Test
    fun `resend returns before account lookup challenge creation and mail delivery`() {
        val registered = AuthTestData(mockMvc, fakeEmailSender).register()
        val before = fakeEmailSender.messages.size
        val user = users.findByEmailNormalized(registered.email)!!
        val challengeBefore = challenges.findAllByUser_IdAndTypeAndConsumedAtIsNull(
            user.id!!,
            AuthChallengeType.EMAIL_VERIFICATION,
        ).single().id

        resend(registered.email).andExpect { status { isAccepted() } }

        assertEquals(1, dispatcher.queuedCount())
        assertEquals(before, fakeEmailSender.messages.size)
        assertEquals(
            challengeBefore,
            challenges.findAllByUser_IdAndTypeAndConsumedAtIsNull(
                user.id!!,
                AuthChallengeType.EMAIL_VERIFICATION,
            ).single().id,
        )
        dispatcher.runAll()
        assertEquals(before + 1, fakeEmailSender.messages.size)
    }

    @Test
    fun `existing and missing accounts receive identical rejection response`() {
        val registered = AuthTestData(mockMvc, fakeEmailSender).register()
        dispatcher.reject()

        val existing = resend(registered.email).andExpect {
            status { isServiceUnavailable() }
            jsonPath("$.status") { value(503) }
            jsonPath("$.code") { value("AUTH_ASYNC_UNAVAILABLE") }
            jsonPath("$.error") { value("Service Unavailable") }
            jsonPath("$.message") {
                value("Unable to accept the request at this time. Please try again later.")
            }
            jsonPath("$.fieldErrors") { isArray() }
            jsonPath("$.fieldErrors.length()") { value(0) }
        }.andReturn().response.contentAsString
        val missing = resend("missing-${UUID.randomUUID()}@example.com").andExpect {
            status { isServiceUnavailable() }
            jsonPath("$.status") { value(503) }
            jsonPath("$.code") { value("AUTH_ASYNC_UNAVAILABLE") }
            jsonPath("$.error") { value("Service Unavailable") }
            jsonPath("$.message") {
                value("Unable to accept the request at this time. Please try again later.")
            }
            jsonPath("$.fieldErrors") { isArray() }
            jsonPath("$.fieldErrors.length()") { value(0) }
        }.andReturn().response.contentAsString

        val existingJson = mapper.readTree(existing)
        val missingJson = mapper.readTree(missing)
        listOf("status", "code", "error", "message", "fieldErrors").forEach { field ->
            assertEquals(existingJson[field], missingJson[field], "Mismatch in $field")
        }
    }

    private fun resend(email: String) =
        mockMvc.post("/api/auth/resend-verification") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"email":"$email"}"""
        }
}
