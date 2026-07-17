package com.example.app

import com.example.app.model.Budget
import com.example.app.support.PostgresIntegrationTest
import com.fasterxml.jackson.core.type.TypeReference
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.security.test.context.support.WithMockUser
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
@WithMockUser(authorities = ["SCOPE_account:read", "SCOPE_account:write"])
class BudgetApiTest {

    @Autowired
    private lateinit var mockMvc: MockMvc

    private val objectMapper = jacksonObjectMapper().findAndRegisterModules()

    @Test
    fun `should preserve budget success API contract`() {
        val category = "Foundation Test Budget"

        mockMvc.perform(
            post("/api/budgets")
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    """
                    {
                      "category": "$category",
                      "limit": 321.00
                    }
                    """.trimIndent()
                )
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.category").value(category))
            .andExpect(jsonPath("$.limit").value(321.00))
            .andExpect(jsonPath("$.spent").value(0))

        val listResult = mockMvc.perform(get("/api/budgets"))
            .andExpect(status().isOk)
            .andReturn()

        val budgets = objectMapper.readValue(
            listResult.response.contentAsString,
            object : TypeReference<List<Budget>>() {}
        )
        val savedBudget = budgets.singleOrNull { it.category == category }
        assertNotNull(savedBudget)
        assertEquals(0, savedBudget!!.limit.compareTo(BigDecimal("321.00")))
        assertEquals(0, savedBudget.spent.compareTo(BigDecimal.ZERO))

        mockMvc.perform(delete("/api/budgets/{category}", category))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.message").value("Budget deleted"))
    }
}
