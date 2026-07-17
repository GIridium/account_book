package com.example.app.support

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

    data class RegisteredUser(val email: String, val code: String)
}
