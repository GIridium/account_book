package com.example.app

import com.example.app.model.Budget
import com.example.app.support.AuthTestData
import com.example.app.support.FakeEmailSender
import com.example.app.support.PostgresIntegrationTest
import com.fasterxml.jackson.core.type.TypeReference
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal

@PostgresIntegrationTest
@Transactional
class BudgetApiTest {
    @Autowired lateinit var mockMvc: MockMvc
    @Autowired lateinit var fakeEmailSender: FakeEmailSender
    private val objectMapper = jacksonObjectMapper().findAndRegisterModules()

    @Test
    fun `should preserve budget success API contract`() {
        val token = AuthTestData(mockMvc, fakeEmailSender).activeSession().accessToken
        val category = "Foundation Test Budget"
        mockMvc.perform(
            post("/api/budgets")
                .header("Authorization", "Bearer $token")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"category":"$category","limit":321.00}""")
        ).andExpect(status().isOk)
            .andExpect(jsonPath("$.category").value(category))
            .andExpect(jsonPath("$.limit").value(321.00))
            .andExpect(jsonPath("$.spent").value(0))
        val listResult = mockMvc.perform(
            get("/api/budgets").header("Authorization", "Bearer $token")
        ).andExpect(status().isOk).andReturn()
        val budgets = objectMapper.readValue(
            listResult.response.contentAsString,
            object : TypeReference<List<Budget>>() {},
        )
        val saved = budgets.singleOrNull { it.category == category }
        assertNotNull(saved)
        assertEquals(0, saved!!.limit.compareTo(BigDecimal("321.00")))
        mockMvc.perform(
            delete("/api/budgets/{category}", category).header("Authorization", "Bearer $token")
        ).andExpect(status().isOk)
            .andExpect(jsonPath("$.message").value("Budget deleted"))
    }

    @Test
    fun `delete missing budget returns resource not found`() {
        val token = AuthTestData(mockMvc, fakeEmailSender).activeSession().accessToken
        mockMvc.perform(
            delete("/api/budgets/{category}", "missing-budget")
                .header("Authorization", "Bearer $token")
        ).andExpect(status().isNotFound)
            .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"))
    }
}
