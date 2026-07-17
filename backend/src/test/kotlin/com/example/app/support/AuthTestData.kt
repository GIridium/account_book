package com.example.app.support

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.post
import java.util.UUID

class AuthTestData(
    private val mockMvc: MockMvc,
    private val emailSender: FakeEmailSender,
) {
    fun register(): RegisteredUser {
        val suffix = UUID.randomUUID().toString().replace("-", "")
        val email = "$suffix@example.com"
        mockMvc.post("/api/auth/register") {
            contentType = MediaType.APPLICATION_JSON
            content = """
                {
                  "username": "user-$suffix",
                  "email": "$email",
                  "password": "strong passphrase"
                }
            """.trimIndent()
        }.andReturn().also { require(it.response.status == 201) }
        return RegisteredUser(
            email = email,
            code = emailSender.messages.last { it.email == email }.code,
        )
    }

    fun activeSession(): ActiveSession {
        val registered = register()
        val response = mockMvc.post("/api/auth/verify-email") {
            contentType = MediaType.APPLICATION_JSON
            content = """
                {
                  "email":"${registered.email}",
                  "code":"${registered.code}",
                  "deviceId":"business-${UUID.randomUUID()}",
                  "deviceName":"Business Test"
                }
            """.trimIndent()
        }.andReturn().response
        require(response.status == 200)
        val json = jacksonObjectMapper().readTree(response.contentAsString)
        return ActiveSession(
            userId = json["user"]["id"].asLong(),
            email = registered.email,
            accessToken = json["accessToken"].asText(),
        )
    }

    data class RegisteredUser(val email: String, val code: String)
    data class ActiveSession(val userId: Long, val email: String, val accessToken: String)
}
