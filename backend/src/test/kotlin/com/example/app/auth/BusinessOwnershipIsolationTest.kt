package com.example.app.auth

import com.example.app.model.CategoryEntity
import com.example.app.repository.CategoryRepository
import com.example.app.repository.UserRepository
import com.example.app.support.AuthTestData
import com.example.app.support.FakeEmailSender
import com.example.app.support.PostgresIntegrationTest
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.util.UUID

@PostgresIntegrationTest
@Transactional
class BusinessOwnershipIsolationTest {
    @Autowired lateinit var mockMvc: MockMvc
    @Autowired lateinit var fakeEmailSender: FakeEmailSender
    @Autowired lateinit var categories: CategoryRepository
    @Autowired lateinit var users: UserRepository
    private val mapper = jacksonObjectMapper().findAndRegisterModules()

    @BeforeEach
    fun reset() = fakeEmailSender.reset()

    @Test
    fun `user lists only own transactions and cross user operations return 404`() {
        val a = active()
        val b = active()
        val systemCategory = categories.findByName("餐饮")!!
        val id = createTransaction(a.accessToken, systemCategory.code)

        mockMvc.get("/api/transactions") { header("Authorization", "Bearer ${b.accessToken}") }.andExpect {
            status { isOk() }
            jsonPath("$[?(@.id == $id)]") { isEmpty() }
        }
        mockMvc.get("/api/transactions/$id") { header("Authorization", "Bearer ${b.accessToken}") }.andExpect { resourceNotFound() }
        mockMvc.put("/api/transactions/$id") {
            header("Authorization", "Bearer ${b.accessToken}")
            contentType = MediaType.APPLICATION_JSON
            content = transactionUpdateJson(systemCategory.code)
        }.andExpect { resourceNotFound() }
        mockMvc.delete("/api/transactions/$id") {
            header("Authorization", "Bearer ${b.accessToken}")
            param("bookKey", "personal")
            param("mutationId", UUID.randomUUID().toString())
            param("expectedVersion", "1")
        }.andExpect { resourceNotFound() }
    }

    @Test
    fun `budgets are isolated by current user`() {
        val a = active()
        val b = active()
        val category = "expense.food"
        setBudget(a.accessToken, category, "100.00")
        setBudget(b.accessToken, category, "200.00")
        mockMvc.get("/api/budgets") { header("Authorization", "Bearer ${a.accessToken}") }.andExpect {
            status { isOk() }
            jsonPath("$[?(@.categoryCode == '$category')].limit") { value(100.00) }
        }
        mockMvc.get("/api/budgets") { header("Authorization", "Bearer ${b.accessToken}") }.andExpect {
            status { isOk() }
            jsonPath("$[?(@.categoryCode == '$category')].limit") { value(200.00) }
        }
    }

    @Test
    fun `cross user budget deletion is indistinguishable from missing budget`() {
        val owner = active()
        val other = active()
        val category = "expense.transport"
        setBudget(owner.accessToken, category, "100.00")

        val crossUser = mockMvc.delete("/api/budgets/$category") {
            header("Authorization", "Bearer ${other.accessToken}")
            param("bookKey", "personal")
            param("mutationId", UUID.randomUUID().toString())
            param("expectedVersion", "1")
        }.andExpect {
            resourceNotFound()
        }.andReturn().response
        val missing = mockMvc.delete("/api/budgets/$category-missing") {
            header("Authorization", "Bearer ${other.accessToken}")
            param("bookKey", "personal")
            param("mutationId", UUID.randomUUID().toString())
            param("expectedVersion", "1")
        }.andExpect {
            resourceNotFound()
        }.andReturn().response

        org.junit.jupiter.api.Assertions.assertEquals(crossUser.status, missing.status)
        val crossUserJson = mapper.readTree(crossUser.contentAsString)
        val missingJson = mapper.readTree(missing.contentAsString)
        listOf("status", "code", "error", "message", "fieldErrors").forEach { field ->
            org.junit.jupiter.api.Assertions.assertEquals(
                crossUserJson[field],
                missingJson[field],
                "Mismatch in $field",
            )
        }
    }

    @Test
    fun `system category is shared but user category is owner only`() {
        val a = active()
        val b = active()
        val owned = categories.saveAndFlush(
            CategoryEntity(
                name = "owned-${UUID.randomUUID()}",
                type = "EXPENSE",
                user = users.findById(a.userId).orElseThrow(),
            )
        )
        val system = categories.findByName("餐饮")!!
        createTransaction(a.accessToken, system.code)
        createTransaction(b.accessToken, system.code)
        createTransaction(a.accessToken, owned.code)
        mockMvc.post("/api/transactions") {
            header("Authorization", "Bearer ${b.accessToken}")
            contentType = MediaType.APPLICATION_JSON
            content = transactionCreateJson(owned.code)
        }.andExpect { resourceNotFound() }
    }

    private fun active() = AuthTestData(mockMvc, fakeEmailSender).activeSession()

    private fun createTransaction(token: String, categoryCode: String): Long {
        val response = mockMvc.post("/api/transactions") {
            header("Authorization", "Bearer $token")
            contentType = MediaType.APPLICATION_JSON
            content = transactionCreateJson(categoryCode)
        }.andExpect { status { isCreated() } }.andReturn().response
        return mapper.readTree(response.contentAsString)["id"].asLong()
    }

    private fun transactionCreateJson(categoryCode: String) = """
        {
          "bookKey":"personal",
          "clientTransactionId":"${UUID.randomUUID()}",
          "mutationId":"${UUID.randomUUID()}",
          "amount":12.34,
          "categoryCode":"$categoryCode",
          "date":"${LocalDate.now()}",
          "remark":"ownership"
        }
    """.trimIndent()

    private fun transactionUpdateJson(categoryCode: String) = """
        {
          "bookKey":"personal",
          "mutationId":"${UUID.randomUUID()}",
          "expectedVersion":1,
          "amount":12.34,
          "categoryCode":"$categoryCode",
          "date":"${LocalDate.now()}",
          "remark":"ownership"
        }
    """.trimIndent()

    private fun setBudget(token: String, category: String, limit: String) {
        mockMvc.post("/api/budgets") {
            header("Authorization", "Bearer $token")
            contentType = MediaType.APPLICATION_JSON
            content = """
                {
                  "bookKey":"personal",
                  "categoryCode":"$category",
                  "limit":$limit,
                  "mutationId":"${UUID.randomUUID()}",
                  "expectedVersion":0
                }
            """.trimIndent()
        }.andExpect { status { isOk() } }
    }

    private fun org.springframework.test.web.servlet.MockMvcResultMatchersDsl.resourceNotFound() {
        status { isNotFound() }
        jsonPath("$.code") { value("RESOURCE_NOT_FOUND") }
    }
}
