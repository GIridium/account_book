package com.example.app

import com.example.app.model.CategoryEntity
import com.example.app.repository.BudgetRepository
import com.example.app.repository.CategoryRepository
import com.example.app.repository.UserRepository
import com.example.app.support.AuthTestData
import com.example.app.support.FakeEmailSender
import com.example.app.support.PostgresIntegrationTest
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

@PostgresIntegrationTest
@Transactional
class BudgetApiTest {
    @Autowired lateinit var mockMvc: MockMvc
    @Autowired lateinit var fakeEmailSender: FakeEmailSender
    @Autowired lateinit var budgetRepository: BudgetRepository
    @Autowired lateinit var categoryRepository: CategoryRepository
    @Autowired lateinit var userRepository: UserRepository
    private val mapper = jacksonObjectMapper().findAndRegisterModules()

    @BeforeEach
    fun reset() = fakeEmailSender.reset()

    @Test
    fun `create requires expected version zero and same mutation replays before version check`() {
        val session = active()
        val mutationId = UUID.randomUUID()
        val body = budgetBody("expense.food", "321.00", mutationId, 0)

        val created = postBudget(session.accessToken, body)
        assertEquals("personal", created["bookKey"].asText())
        assertEquals("expense.food", created["categoryCode"].asText())
        assertEquals(1L, created["version"].asLong())
        assertEquals(mutationId.toString(), created["lastMutationId"].asText())

        val replay = postBudget(session.accessToken, body)
        assertEquals(1L, replay["version"].asLong())
        assertEquals(
            1L,
            budgetRepository.countByUser_IdAndBookKeyAndCategoryCode(
                session.userId,
                "personal",
                "expense.food",
            ),
        )

        mockMvc.post("/api/budgets") {
            header("Authorization", "Bearer ${session.accessToken}")
            contentType = MediaType.APPLICATION_JSON
            content = budgetBody("expense.food", "322.00", mutationId, 0)
        }.andExpect {
            status { isConflict() }
            jsonPath("$.code") { value("IDEMPOTENCY_CONFLICT") }
        }
        mockMvc.post("/api/budgets") {
            header("Authorization", "Bearer ${session.accessToken}")
            contentType = MediaType.APPLICATION_JSON
            content = budgetBody("expense.food", "321.00", UUID.randomUUID(), 1)
        }.andExpect {
            status { isOk() }
            jsonPath("$.version") { value(2) }
        }
    }

    @Test
    fun `budget version conflicts and missing version are rejected`() {
        val session = active()
        postBudget(
            session.accessToken,
            budgetBody("expense.transport", "100.00", UUID.randomUUID(), 0),
        )

        mockMvc.post("/api/budgets") {
            header("Authorization", "Bearer ${session.accessToken}")
            contentType = MediaType.APPLICATION_JSON
            content = budgetBody("expense.transport", "200.00", UUID.randomUUID(), 0)
        }.andExpect {
            status { isConflict() }
            jsonPath("$.code") { value("VERSION_CONFLICT") }
        }
        mockMvc.post("/api/budgets") {
            header("Authorization", "Bearer ${session.accessToken}")
            contentType = MediaType.APPLICATION_JSON
            content = budgetBody("expense.transport", "200.00", UUID.randomUUID(), null)
        }.andExpect {
            status { isBadRequest() }
            jsonPath("$.code") { value("EXPECTED_VERSION_REQUIRED") }
        }
    }

    @Test
    fun `budget requires personal book and accessible category code`() {
        val owner = active()
        val other = active()
        val privateCode = "user.${UUID.randomUUID()}"
        categoryRepository.saveAndFlush(
            CategoryEntity(
                name = "private budget",
                code = privateCode,
                user = userRepository.findById(owner.userId).orElseThrow(),
            )
        )

        mockMvc.post("/api/budgets") {
            header("Authorization", "Bearer ${other.accessToken}")
            contentType = MediaType.APPLICATION_JSON
            content = budgetBody(privateCode, "100.00", UUID.randomUUID(), 0)
        }.andExpect {
            status { isNotFound() }
            jsonPath("$.code") { value("RESOURCE_NOT_FOUND") }
        }
        mockMvc.post("/api/budgets") {
            header("Authorization", "Bearer ${owner.accessToken}")
            contentType = MediaType.APPLICATION_JSON
            content = budgetBody(privateCode, "100.00", UUID.randomUUID(), 0, "shared:1")
        }.andExpect {
            status { isBadRequest() }
            jsonPath("$.code") { value("UNSUPPORTED_BOOK_KEY") }
        }
    }

    @Test
    fun `budget delete keeps 200 message and does not replay physical deletion`() {
        val owner = active()
        val other = active()
        postBudget(
            owner.accessToken,
            budgetBody("expense.shopping", "100.00", UUID.randomUUID(), 0),
        )

        mockMvc.delete("/api/budgets/expense.shopping") {
            header("Authorization", "Bearer ${owner.accessToken}")
            param("bookKey", "personal")
            param("mutationId", UUID.randomUUID().toString())
        }.andExpect {
            status { isBadRequest() }
            jsonPath("$.code") { value("EXPECTED_VERSION_REQUIRED") }
        }
        mockMvc.delete("/api/budgets/expense.shopping") {
            header("Authorization", "Bearer ${other.accessToken}")
            param("bookKey", "personal")
            param("mutationId", UUID.randomUUID().toString())
            param("expectedVersion", "1")
        }.andExpect {
            status { isNotFound() }
            jsonPath("$.code") { value("RESOURCE_NOT_FOUND") }
        }
        mockMvc.delete("/api/budgets/expense.shopping") {
            header("Authorization", "Bearer ${owner.accessToken}")
            param("bookKey", "personal")
            param("mutationId", UUID.randomUUID().toString())
            param("expectedVersion", "1")
        }.andExpect {
            status { isOk() }
            jsonPath("$.message") { value("Budget deleted") }
        }
        mockMvc.delete("/api/budgets/expense.shopping") {
            header("Authorization", "Bearer ${owner.accessToken}")
            param("bookKey", "personal")
            param("mutationId", UUID.randomUUID().toString())
            param("expectedVersion", "1")
        }.andExpect {
            status { isNotFound() }
            jsonPath("$.code") { value("RESOURCE_NOT_FOUND") }
        }
    }

    @Test
    fun `budget list returns current user V5 response only`() {
        val session = active()
        postBudget(
            session.accessToken,
            budgetBody("expense.entertainment", "88.00", UUID.randomUUID(), 0),
        )
        mockMvc.get("/api/budgets") {
            header("Authorization", "Bearer ${session.accessToken}")
        }.andExpect {
            status { isOk() }
            jsonPath("$[0].bookKey") { value("personal") }
            jsonPath("$[0].categoryCode") { value("expense.entertainment") }
            jsonPath("$[0].version") { value(1) }
            jsonPath("$[0].category") { doesNotExist() }
        }
    }

    private fun active() = AuthTestData(mockMvc, fakeEmailSender).activeSession()

    private fun postBudget(token: String, body: String): JsonNode =
        mockMvc.post("/api/budgets") {
            header("Authorization", "Bearer $token")
            contentType = MediaType.APPLICATION_JSON
            content = body
        }.andExpect {
            status { isOk() }
        }.andReturn().response.contentAsString.let(mapper::readTree)

    private fun budgetBody(
        categoryCode: String,
        limit: String,
        mutationId: UUID,
        expectedVersion: Long?,
        bookKey: String = "personal",
    ): String = mapper.writeValueAsString(
        mapOf(
            "bookKey" to bookKey,
            "categoryCode" to categoryCode,
            "limit" to limit,
            "mutationId" to mutationId,
            "expectedVersion" to expectedVersion,
        )
    )
}
