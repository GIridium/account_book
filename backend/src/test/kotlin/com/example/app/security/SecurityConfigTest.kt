package com.example.app.security

import com.example.app.support.PostgresIntegrationTest
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get

@PostgresIntegrationTest
class SecurityConfigTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @Test
    fun `health remains public`() {
        mockMvc.get("/api/health")
            .andExpect { status { isOk() } }
    }

    @Test
    fun `business api without token returns uniform json 401`() {
        mockMvc.get("/api/transactions")
            .andExpect {
                status { isUnauthorized() }
                jsonPath("$.code") { value("AUTHENTICATION_REQUIRED") }
                jsonPath("$.fieldErrors") { isArray() }
                content { contentTypeCompatibleWith("application/json") }
            }
    }

    @Test
    fun `insufficient scope returns uniform json 403`() {
        mockMvc.get("/api/transactions") {
            with(
                jwt()
                    .jwt { it.subject("1").claim("sid", UUID_VALUE) }
                    .authorities(SimpleGrantedAuthority("SCOPE_profile"))
            )
        }.andExpect {
            status { isForbidden() }
            jsonPath("$.code") { value("ACCESS_DENIED") }
            jsonPath("$.fieldErrors") { isArray() }
        }
    }

    private companion object {
        const val UUID_VALUE = "11111111-1111-1111-1111-111111111111"
    }
}
