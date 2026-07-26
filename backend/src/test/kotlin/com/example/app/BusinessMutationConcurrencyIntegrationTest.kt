package com.example.app

import com.example.app.repository.BillRepository
import com.example.app.repository.BudgetRepository
import com.example.app.repository.UserRepository
import com.example.app.support.AuthTestData
import com.example.app.support.FakeEmailSender
import com.example.app.support.PostgresIntegrationTest
import com.example.app.support.TestAuthMailTaskDispatcher
import com.example.app.support.TestAuthRateLimiter
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.post
import org.springframework.transaction.support.TransactionTemplate
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@PostgresIntegrationTest
class BusinessMutationConcurrencyIntegrationTest {
    @Autowired lateinit var mockMvc: MockMvc
    @Autowired lateinit var emailSender: FakeEmailSender
    @Autowired lateinit var rateLimiter: TestAuthRateLimiter
    @Autowired lateinit var mailTaskDispatcher: TestAuthMailTaskDispatcher
    @Autowired lateinit var users: UserRepository
    @Autowired lateinit var bills: BillRepository
    @Autowired lateinit var budgets: BudgetRepository
    @Autowired lateinit var jdbc: JdbcTemplate
    @Autowired lateinit var transactionTemplate: TransactionTemplate

    private val mapper = jacksonObjectMapper().findAndRegisterModules()
    private val usersToDelete = mutableSetOf<Long>()

    @BeforeEach
    fun reset() {
        emailSender.reset()
        rateLimiter.reset()
        mailTaskDispatcher.reset()
    }

    @AfterEach
    fun cleanup() {
        mailTaskDispatcher.reset()
        try {
            transactionTemplate.executeWithoutResult {
                usersToDelete.forEach { userId ->
                    jdbc.update(
                        "DELETE FROM refresh_tokens WHERE session_id IN (SELECT id FROM auth_sessions WHERE user_id = ?)",
                        userId,
                    )
                    jdbc.update("DELETE FROM auth_sessions WHERE user_id = ?", userId)
                    jdbc.update("DELETE FROM auth_challenges WHERE user_id = ?", userId)
                    jdbc.update("DELETE FROM bills WHERE user_id = ?", userId)
                    jdbc.update("DELETE FROM budgets WHERE user_id = ?", userId)
                    jdbc.update("DELETE FROM categories WHERE user_id = ?", userId)
                    jdbc.update("DELETE FROM saving_goals WHERE user_id = ?", userId)
                    jdbc.update(
                        "DELETE FROM shared_book_members WHERE user_id = ? OR shared_book_id IN " +
                            "(SELECT id FROM shared_books WHERE creator_id = ?)",
                        userId,
                        userId,
                    )
                    jdbc.update("DELETE FROM shared_books WHERE creator_id = ?", userId)
                    jdbc.update("DELETE FROM users WHERE id = ?", userId)
                }
            }
        } finally {
            usersToDelete.clear()
            emailSender.reset()
            rateLimiter.reset()
            mailTaskDispatcher.reset()
        }
    }

    @Test
    fun `same transaction create request concurrently returns created and replay`() {
        val active = active()
        val clientTransactionId = UUID.randomUUID()
        val mutationId = UUID.randomUUID()
        val body = transactionBody(clientTransactionId, mutationId, "100.00", "  lunch  ")

        val responses = concurrently(
            { post("/api/transactions", active.accessToken, body) },
            { post("/api/transactions", active.accessToken, body) },
        )

        assertEquals(listOf(200, 201), responses.map { it.status }.sorted())
        assertEquals(1L, bills.countByUser_IdAndBookKeyAndClientTransactionId(
            active.userId,
            PERSONAL_BOOK,
            clientTransactionId,
        ))
        assertEquals(1, responses.map { it.json["id"].asLong() }.toSet().size)
        assertEquals(1, responses.map { it.json["lastMutationId"].asText() }.toSet().size)
        assertTrue(responses.all { it.json["version"].asLong() == 1L })
    }

    @Test
    fun `different transaction content concurrently returns created and idempotency conflict`() {
        val active = active()
        val clientTransactionId = UUID.randomUUID()
        val mutationId = UUID.randomUUID()

        val responses = concurrently(
            {
                post(
                    "/api/transactions",
                    active.accessToken,
                    transactionBody(clientTransactionId, mutationId, "100.00", "first"),
                )
            },
            {
                post(
                    "/api/transactions",
                    active.accessToken,
                    transactionBody(clientTransactionId, mutationId, "200.00", "second"),
                )
            },
        )

        assertEquals(listOf(201, 409), responses.map { it.status }.sorted())
        assertNotEquals(500, responses[0].status)
        assertNotEquals(500, responses[1].status)
        assertEquals(
            "IDEMPOTENCY_CONFLICT",
            responses.single { it.status == 409 }.json["code"].asText(),
        )
        assertEquals(1L, bills.countByUser_IdAndBookKeyAndClientTransactionId(
            active.userId,
            PERSONAL_BOOK,
            clientTransactionId,
        ))
    }

    @Test
    fun `same budget mutation concurrently replays one version one row`() {
        val active = active()
        val mutationId = UUID.randomUUID()
        val body = budgetBody(mutationId, "300.00")

        val responses = concurrently(
            { post("/api/budgets", active.accessToken, body) },
            { post("/api/budgets", active.accessToken, body) },
        )

        assertEquals(listOf(200, 200), responses.map { it.status }.sorted())
        assertEquals(1L, budgets.countByUser_IdAndBookKeyAndCategoryCode(
            active.userId,
            PERSONAL_BOOK,
            BUDGET_CATEGORY,
        ))
        assertTrue(responses.all { it.json["version"].asLong() == 1L })
    }

    @Test
    fun `different budget content with same mutation concurrently conflicts without server error`() {
        val active = active()
        val mutationId = UUID.randomUUID()

        val responses = concurrently(
            { post("/api/budgets", active.accessToken, budgetBody(mutationId, "300.00")) },
            { post("/api/budgets", active.accessToken, budgetBody(mutationId, "400.00")) },
        )

        assertEquals(listOf(200, 409), responses.map { it.status }.sorted())
        assertNotEquals(500, responses[0].status)
        assertNotEquals(500, responses[1].status)
        assertEquals(
            "IDEMPOTENCY_CONFLICT",
            responses.single { it.status == 409 }.json["code"].asText(),
        )
        assertEquals(1L, budgets.countByUser_IdAndBookKeyAndCategoryCode(
            active.userId,
            PERSONAL_BOOK,
            BUDGET_CATEGORY,
        ))
    }

    private fun active(): Active {
        val registered = AuthTestData(mockMvc, emailSender).register()
        val userId = requireNotNull(users.findByEmailNormalized(registered.email)?.id)
        usersToDelete += userId
        val response = mockMvc.post("/api/auth/verify-email") {
            contentType = MediaType.APPLICATION_JSON
            content = mapper.writeValueAsString(
                mapOf(
                    "email" to registered.email,
                    "code" to registered.code,
                    "deviceId" to "business-concurrency-${UUID.randomUUID()}",
                    "deviceName" to "Business Concurrency",
                )
            )
        }.andReturn().response
        require(response.status == 200)
        val json = mapper.readTree(response.contentAsString)
        return Active(userId, json["accessToken"].asText())
    }

    private fun post(path: String, token: String, body: String): Response {
        val servletResponse = mockMvc.post(path) {
            header("Authorization", "Bearer $token")
            contentType = MediaType.APPLICATION_JSON
            content = body
        }.andReturn().response
        val json = servletResponse.contentAsString
            .takeIf { it.isNotBlank() }
            ?.let(mapper::readTree)
            ?: mapper.createObjectNode()
        return Response(servletResponse.status, json)
    }

    private fun concurrently(
        first: () -> Response,
        second: () -> Response,
    ): List<Response> {
        val ready = CountDownLatch(2)
        val release = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        val futures = listOf(first, second).map { request ->
            executor.submit(Callable {
                ready.countDown()
                check(release.await(5, TimeUnit.SECONDS)) { "request release timed out" }
                request()
            })
        }
        return try {
            check(ready.await(5, TimeUnit.SECONDS)) { "requests did not become ready" }
            release.countDown()
            futures.map { it.get(15, TimeUnit.SECONDS) }
        } finally {
            release.countDown()
            futures.filterNot { it.isDone }.forEach { it.cancel(true) }
            executor.shutdownNow()
            check(executor.awaitTermination(5, TimeUnit.SECONDS)) {
                "request executor did not terminate"
            }
        }
    }

    private fun transactionBody(
        clientTransactionId: UUID,
        mutationId: UUID,
        amount: String,
        remark: String,
    ): String = mapper.writeValueAsString(
        mapOf(
            "bookKey" to PERSONAL_BOOK,
            "clientTransactionId" to clientTransactionId,
            "mutationId" to mutationId,
            "amount" to amount,
            "categoryCode" to "expense.food",
            "remark" to remark,
            "merchant" to null,
            "date" to LocalDate.of(2026, 7, 26),
        )
    )

    private fun budgetBody(mutationId: UUID, limit: String): String =
        mapper.writeValueAsString(
            mapOf(
                "bookKey" to PERSONAL_BOOK,
                "categoryCode" to BUDGET_CATEGORY,
                "limit" to limit,
                "mutationId" to mutationId,
                "expectedVersion" to 0,
            )
        )

    private data class Active(val userId: Long, val accessToken: String)
    private data class Response(val status: Int, val json: JsonNode)

    private companion object {
        const val PERSONAL_BOOK = "personal"
        const val BUDGET_CATEGORY = "expense.shopping"
    }
}
