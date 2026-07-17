package com.example.app

import com.example.app.dto.CreateTransactionRequest
import com.example.app.dto.UpdateTransactionRequest
import com.example.app.model.Transaction
import com.example.app.repository.CategoryRepository
import com.example.app.support.AuthTestData
import com.example.app.support.FakeEmailSender
import com.example.app.support.PostgresIntegrationTest
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.LocalDate

@PostgresIntegrationTest
@Transactional
class TransactionApiTest {
    @Autowired lateinit var mockMvc: MockMvc
    @Autowired lateinit var categoryRepository: CategoryRepository
    @Autowired lateinit var fakeEmailSender: FakeEmailSender
    private val objectMapper = jacksonObjectMapper().findAndRegisterModules()

    @Test
    fun `should create retrieve update and delete a transaction`() {
        val token = AuthTestData(mockMvc, fakeEmailSender).activeSession().accessToken
        val category = categoryRepository.findByName("餐饮")
        assertNotNull(category)
        val categoryId = category!!.id!!
        val createReq = CreateTransactionRequest(
            amount = BigDecimal("100.50"),
            categoryId = categoryId,
            remark = "Lunch with friends",
            merchant = "Tasty Restaurant",
            date = LocalDate.now(),
        )
        val createResult = mockMvc.perform(
            post("/api/transactions")
                .header("Authorization", "Bearer $token")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(createReq))
        ).andExpect(status().isCreated)
            .andExpect(jsonPath("$.amount").value(100.50))
            .andReturn()
        val transactionId = objectMapper.readValue(
            createResult.response.contentAsString,
            Transaction::class.java,
        ).id

        mockMvc.perform(get("/api/transactions/$transactionId").header("Authorization", "Bearer $token"))
            .andExpect(status().isOk)
        val updateReq = UpdateTransactionRequest(
            amount = BigDecimal("200.00"),
            categoryId = categoryId,
            remark = "Updated Lunch",
            merchant = "Fancy Restaurant",
            date = LocalDate.now().minusDays(1),
        )
        mockMvc.perform(
            put("/api/transactions/$transactionId")
                .header("Authorization", "Bearer $token")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(updateReq))
        ).andExpect(status().isOk)
        mockMvc.perform(delete("/api/transactions/$transactionId").header("Authorization", "Bearer $token"))
            .andExpect(status().isNoContent)
        mockMvc.perform(get("/api/transactions/$transactionId").header("Authorization", "Bearer $token"))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"))
    }
}
