package com.example.app

import com.example.app.model.CategoryEntity
import com.example.app.repository.BillRepository
import com.example.app.repository.CategoryRepository
import com.example.app.repository.UserRepository
import com.example.app.support.AuthTestData
import com.example.app.support.FakeEmailSender
import com.example.app.support.PostgresIntegrationTest
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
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
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

@PostgresIntegrationTest
@Transactional
class TransactionApiTest {
    @Autowired lateinit var mockMvc: MockMvc
    @Autowired lateinit var categoryRepository: CategoryRepository
    @Autowired lateinit var userRepository: UserRepository
    @Autowired lateinit var billRepository: BillRepository
    @Autowired lateinit var fakeEmailSender: FakeEmailSender
    private val mapper = jacksonObjectMapper().findAndRegisterModules()

    @BeforeEach
    fun reset() = fakeEmailSender.reset()

    @Test
    fun `create is idempotent by client transaction id and preserves decimal response`() {
        val session = active()
        val categoryCode = "expense.food"
        val clientId = UUID.randomUUID()
        val mutationId = UUID.randomUUID()
        val body = createBody(categoryCode, clientId, mutationId, amount = "100.50", remark = "  lunch  ")

        val created = postTransaction(session.accessToken, body, 201)
        assertEquals("personal", created["bookKey"].asText())
        assertEquals(clientId.toString(), created["clientTransactionId"].asText())
        assertEquals(categoryCode, created["categoryCode"].asText())
        assertEquals(0, BigDecimal("100.50").compareTo(created["amount"].decimalValue()))
        assertEquals("lunch", created["remark"].asText())
        assertEquals(1L, created["version"].asLong())
        assertEquals(mutationId.toString(), created["lastMutationId"].asText())
        assertFalse(created.has("categoryId"))

        val replay = postTransaction(session.accessToken, body, 200)
        assertEquals(created["id"].asLong(), replay["id"].asLong())
        assertEquals(1L, replay["version"].asLong())
        assertEquals(
            1L,
            billRepository.countByUser_IdAndBookKeyAndClientTransactionId(
                session.userId,
                "personal",
                clientId,
            ),
        )

        mockMvc.post("/api/transactions") {
            header("Authorization", "Bearer ${session.accessToken}")
            contentType = MediaType.APPLICATION_JSON
            content = createBody(categoryCode, clientId, UUID.randomUUID(), amount = "100.51")
        }.andExpect {
            status { isConflict() }
            jsonPath("$.code") { value("IDEMPOTENCY_CONFLICT") }
        }
        assertEquals(
            1L,
            billRepository.countByUser_IdAndBookKeyAndClientTransactionId(
                session.userId,
                "personal",
                clientId,
            ),
        )
    }

    @Test
    fun `update checks same mutation content before expected version and increments once`() {
        val session = active()
        val created = postTransaction(
            session.accessToken,
            createBody("expense.food", UUID.randomUUID(), UUID.randomUUID()),
            201,
        )
        val id = created["id"].asLong()
        val updateMutation = UUID.randomUUID()
        val update = updateBody("expense.transport", updateMutation, expectedVersion = 1, amount = "200.00")

        val updated = putTransaction(session.accessToken, id, update, 200)
        assertEquals(2L, updated["version"].asLong())
        assertEquals(updateMutation.toString(), updated["lastMutationId"].asText())
        assertEquals("expense.transport", updated["categoryCode"].asText())

        val replay = putTransaction(session.accessToken, id, update, 200)
        assertEquals(2L, replay["version"].asLong())

        mockMvc.put("/api/transactions/$id") {
            header("Authorization", "Bearer ${session.accessToken}")
            contentType = MediaType.APPLICATION_JSON
            content = updateBody("expense.transport", updateMutation, expectedVersion = 1, amount = "201.00")
        }.andExpect {
            status { isConflict() }
            jsonPath("$.code") { value("IDEMPOTENCY_CONFLICT") }
        }

        mockMvc.put("/api/transactions/$id") {
            header("Authorization", "Bearer ${session.accessToken}")
            contentType = MediaType.APPLICATION_JSON
            content = updateBody("expense.transport", UUID.randomUUID(), expectedVersion = 1, amount = "200.00")
        }.andExpect {
            status { isConflict() }
            jsonPath("$.code") { value("VERSION_CONFLICT") }
        }
        assertEquals(2L, getTransaction(session.accessToken, id)["version"].asLong())
    }

    @Test
    fun `update and delete reject missing expected version and delete remains physical 204`() {
        val session = active()
        val created = postTransaction(
            session.accessToken,
            createBody("expense.food", UUID.randomUUID(), UUID.randomUUID()),
            201,
        )
        val id = created["id"].asLong()

        mockMvc.put("/api/transactions/$id") {
            header("Authorization", "Bearer ${session.accessToken}")
            contentType = MediaType.APPLICATION_JSON
            content = updateBody("expense.food", UUID.randomUUID(), expectedVersion = null)
        }.andExpect {
            status { isBadRequest() }
            jsonPath("$.code") { value("EXPECTED_VERSION_REQUIRED") }
        }
        mockMvc.delete("/api/transactions/$id") {
            header("Authorization", "Bearer ${session.accessToken}")
            param("bookKey", "personal")
            param("mutationId", UUID.randomUUID().toString())
        }.andExpect {
            status { isBadRequest() }
            jsonPath("$.code") { value("EXPECTED_VERSION_REQUIRED") }
        }

        mockMvc.delete("/api/transactions/$id") {
            header("Authorization", "Bearer ${session.accessToken}")
            param("bookKey", "personal")
            param("mutationId", UUID.randomUUID().toString())
            param("expectedVersion", "1")
        }.andExpect {
            status { isNoContent() }
        }
        mockMvc.delete("/api/transactions/$id") {
            header("Authorization", "Bearer ${session.accessToken}")
            param("bookKey", "personal")
            param("mutationId", UUID.randomUUID().toString())
            param("expectedVersion", "1")
        }.andExpect {
            status { isNotFound() }
            jsonPath("$.code") { value("RESOURCE_NOT_FOUND") }
        }
    }

    @Test
    fun `unsupported book and inaccessible category are rejected without leaking ownership`() {
        val owner = active()
        val other = active()
        val privateCode = "user.${UUID.randomUUID()}"
        categoryRepository.saveAndFlush(
            CategoryEntity(
                name = "private",
                code = privateCode,
                user = userRepository.findById(owner.userId).orElseThrow(),
            )
        )

        mockMvc.post("/api/transactions") {
            header("Authorization", "Bearer ${other.accessToken}")
            contentType = MediaType.APPLICATION_JSON
            content = createBody(privateCode, UUID.randomUUID(), UUID.randomUUID())
        }.andExpect {
            status { isNotFound() }
            jsonPath("$.code") { value("RESOURCE_NOT_FOUND") }
        }
        mockMvc.post("/api/transactions") {
            header("Authorization", "Bearer ${owner.accessToken}")
            contentType = MediaType.APPLICATION_JSON
            content = createBody(privateCode, UUID.randomUUID(), UUID.randomUUID(), bookKey = "shared:1")
        }.andExpect {
            status { isBadRequest() }
            jsonPath("$.code") { value("UNSUPPORTED_BOOK_KEY") }
        }
    }

    @Test
    fun `cross user detail update and delete are indistinguishable from missing`() {
        val owner = active()
        val other = active()
        val created = postTransaction(
            owner.accessToken,
            createBody("expense.food", UUID.randomUUID(), UUID.randomUUID()),
            201,
        )
        val id = created["id"].asLong()

        mockMvc.get("/api/transactions/$id") {
            header("Authorization", "Bearer ${other.accessToken}")
        }.andExpect {
            status { isNotFound() }
            jsonPath("$.code") { value("RESOURCE_NOT_FOUND") }
        }
        mockMvc.put("/api/transactions/$id") {
            header("Authorization", "Bearer ${other.accessToken}")
            contentType = MediaType.APPLICATION_JSON
            content = updateBody("expense.food", UUID.randomUUID(), 1)
        }.andExpect {
            status { isNotFound() }
            jsonPath("$.code") { value("RESOURCE_NOT_FOUND") }
        }
        mockMvc.delete("/api/transactions/$id") {
            header("Authorization", "Bearer ${other.accessToken}")
            param("bookKey", "personal")
            param("mutationId", UUID.randomUUID().toString())
            param("expectedVersion", "1")
        }.andExpect {
            status { isNotFound() }
            jsonPath("$.code") { value("RESOURCE_NOT_FOUND") }
        }
    }

    private fun active() = AuthTestData(mockMvc, fakeEmailSender).activeSession()

    private fun postTransaction(token: String, body: String, expectedStatus: Int): JsonNode =
        mockMvc.post("/api/transactions") {
            header("Authorization", "Bearer $token")
            contentType = MediaType.APPLICATION_JSON
            content = body
        }.andExpect {
            status { isEqualTo(expectedStatus) }
        }.andReturn().response.contentAsString.let(mapper::readTree)

    private fun putTransaction(token: String, id: Long, body: String, expectedStatus: Int): JsonNode =
        mockMvc.put("/api/transactions/$id") {
            header("Authorization", "Bearer $token")
            contentType = MediaType.APPLICATION_JSON
            content = body
        }.andExpect {
            status { isEqualTo(expectedStatus) }
        }.andReturn().response.contentAsString.let(mapper::readTree)

    private fun getTransaction(token: String, id: Long): JsonNode =
        mockMvc.get("/api/transactions/$id") {
            header("Authorization", "Bearer $token")
        }.andExpect {
            status { isOk() }
        }.andReturn().response.contentAsString.let(mapper::readTree)

    private fun createBody(
        categoryCode: String,
        clientTransactionId: UUID,
        mutationId: UUID,
        amount: String = "100.00",
        remark: String? = null,
        bookKey: String = "personal",
    ): String = mapper.writeValueAsString(
        mapOf(
            "bookKey" to bookKey,
            "clientTransactionId" to clientTransactionId,
            "mutationId" to mutationId,
            "amount" to amount,
            "categoryCode" to categoryCode,
            "remark" to remark,
            "merchant" to null,
            "date" to LocalDate.of(2026, 7, 24),
        )
    )

    private fun updateBody(
        categoryCode: String,
        mutationId: UUID,
        expectedVersion: Long?,
        amount: String = "100.00",
    ): String = mapper.writeValueAsString(
        mapOf(
            "bookKey" to "personal",
            "mutationId" to mutationId,
            "expectedVersion" to expectedVersion,
            "amount" to amount,
            "categoryCode" to categoryCode,
            "remark" to null,
            "merchant" to null,
            "date" to LocalDate.of(2026, 7, 24),
        )
    )
}
