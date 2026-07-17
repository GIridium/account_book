package com.example.app

import com.example.app.support.PostgresIntegrationTest
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get

@PostgresIntegrationTest
class ApplicationTest {

    @Autowired
    lateinit var mockMvc: MockMvc

    @Test
    fun `health endpoint should return ok`() {
        mockMvc.get("/api/health")
            .andExpect {
                status { isOk() }
                jsonPath("$.status") { value("ok") }
            }
    }
}
