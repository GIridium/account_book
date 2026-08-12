package com.example.account_book.network

import com.example.account_book.network.client.ApiClientFactory
import com.example.account_book.network.model.v5.ApiErrorKind
import com.example.account_book.network.model.v5.ApiErrorParseResult
import com.example.account_book.network.model.v5.ApiErrorParser
import com.example.account_book.network.model.v5.BudgetResponseDto
import com.example.account_book.network.model.v5.CategoryResponseDto
import com.example.account_book.network.model.v5.CreateTransactionRequestDto
import com.example.account_book.network.model.v5.SetBudgetRequestDto
import com.example.account_book.network.model.v5.TransactionResponseDto
import com.example.account_book.network.model.v5.UpdateTransactionRequestDto
import com.google.gson.Gson
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import kotlinx.coroutines.runBlocking
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.net.InetAddress
import java.util.UUID
import java.util.concurrent.TimeUnit

class BusinessContractMockWebServerTest {
    private lateinit var server: MockWebServer
    private val gson = Gson()

    @Before
    fun startServer() {
        server = MockWebServer()
        server.start(InetAddress.getByName("127.0.0.1"), LOOPBACK_PORT)
    }

    @After
    fun stopServer() {
        server.shutdown()
    }

    @Test
    fun transactionV5EndpointsPreserveUuidLongVersionNullableAndExactMoney() = runBlocking {
        val clients = clients()
        enqueueJson(200, "[$TRANSACTION_RESPONSE]")
        enqueueJson(200, TRANSACTION_RESPONSE)
        enqueueJson(201, TRANSACTION_RESPONSE)
        enqueueJson(
            200,
            TRANSACTION_RESPONSE
                .replace("\"amount\":0.01", "\"amount\":123.45")
                .replace("\"version\":1", "\"version\":2"),
        )
        server.enqueue(MockResponse().setResponseCode(204))
        val clientId = UUID.fromString(CLIENT_ID)
        val mutationId = UUID.fromString(MUTATION_ID)

        val listed = clients.businessApi.getTransactions()
        val detail = clients.businessApi.getTransaction(42)
        val created = clients.businessApi.createTransaction(
            CreateTransactionRequestDto("personal", clientId, mutationId, 1, "expense.food", null, null, "2026-08-12"),
        )
        val updated = clients.businessApi.updateTransaction(
            42,
            UpdateTransactionRequestDto("personal", mutationId, 1, 12345, "expense.food", "remark", null, "2026-08-12"),
        )
        val deleted = clients.businessApi.deleteTransaction(42, "personal", mutationId, 2)

        assertEquals(200, listed.code())
        assertEquals(1, listed.body()?.size)
        assertEquals(42L, detail.body()?.id)
        assertEquals(201, created.code())
        assertEquals(1L, created.body()?.amountCents)
        assertNull(created.body()?.remark)
        assertEquals(2L, updated.body()?.version)
        assertEquals(12345L, updated.body()?.amountCents)
        assertEquals(204, deleted.code())

        val expected = listOf(
            "GET" to "/api/transactions",
            "GET" to "/api/transactions/42",
            "POST" to "/api/transactions",
            "PUT" to "/api/transactions/42",
            "DELETE" to "/api/transactions/42?bookKey=personal&mutationId=$MUTATION_ID&expectedVersion=2",
        )
        expected.forEach { (method, path) ->
            val request = checkNotNull(server.takeRequest(1, TimeUnit.SECONDS)) { "Missing $path" }
            assertEquals(method, request.method)
            assertEquals(path, request.path)
        }
    }

    @Test
    fun transactionCreateSupportsFirst201AndIdempotent200() = runBlocking {
        val clients = clients()
        enqueueJson(201, TRANSACTION_RESPONSE)
        enqueueJson(200, TRANSACTION_RESPONSE)
        val request = CreateTransactionRequestDto(
            bookKey = "personal",
            clientTransactionId = UUID.fromString(CLIENT_ID),
            mutationId = UUID.fromString(MUTATION_ID),
            amountCents = 10050,
            categoryCode = "expense.food",
            remark = null,
            merchant = "merchant",
            date = "2026-08-12",
        )

        assertEquals(201, clients.businessApi.createTransaction(request).code())
        assertEquals(200, clients.businessApi.createTransaction(request).code())
    }

    @Test
    fun budgetAndCategoryContractsUseOnlyCurrentBackendFields() = runBlocking {
        val clients = clients()
        enqueueJson(200, "[$BUDGET_RESPONSE]")
        enqueueJson(200, BUDGET_RESPONSE)
        enqueueJson(200, """{"message":"Budget deleted"}""")
        enqueueJson(200, "[$CATEGORY_RESPONSE]")
        val mutationId = UUID.fromString(MUTATION_ID)

        val budgets = clients.businessApi.getBudgets()
        val set = clients.businessApi.setBudget(SetBudgetRequestDto("personal", "expense.food", 0, mutationId, 0))
        val deleted = clients.businessApi.deleteBudget("expense.food", "personal", mutationId, 1)
        val categories = clients.businessApi.getCategories()

        assertEquals(0L, budgets.body()?.single()?.spentCents)
        assertEquals(999999999999L, set.body()?.limitCents)
        assertEquals("Budget deleted", deleted.body()?.message)
        val categoryFields = CategoryResponseDto::class.java.declaredFields
            .filterNot { it.isSynthetic || it.name.startsWith('$') }
            .map { it.name }
        assertEquals(listOf("code", "name", "type", "icon"), categoryFields)
        assertEquals("expense.food", categories.body()?.single()?.code)
        assertFalse(categoryFields.any { it in setOf("id", "userId", "owner", "isSystem") })

        val budgetListRequest = server.takeRequest(1, TimeUnit.SECONDS)
        val budgetSetRequest = server.takeRequest(1, TimeUnit.SECONDS)
        val actualDelete = server.takeRequest(1, TimeUnit.SECONDS)
        val categoryRequest = server.takeRequest(1, TimeUnit.SECONDS)
        assertNotNull(budgetListRequest)
        assertNotNull(budgetSetRequest)
        assertEquals("/api/budgets/expense.food?bookKey=personal&mutationId=$MUTATION_ID&expectedVersion=1", actualDelete?.path)
        assertEquals("/api/categories", categoryRequest?.path)
    }

    @Test
    fun moneyWireUsesDeterministicPlainDecimalAndExactLongCentsRoundTrip() {
        val amounts = listOf(1L, 100L, 999999999999L)
        amounts.forEach { cents ->
            val dto = CreateTransactionRequestDto(
                "personal",
                UUID.fromString(CLIENT_ID),
                UUID.fromString(MUTATION_ID),
                cents,
                "expense.food",
                null,
                null,
                "2026-08-12",
            )
            val json = gson.toJson(dto)
            val amountLexeme = JsonParser.parseString(json).asJsonObject["amount"].toString()
            assertEquals(expectedDecimal(cents), amountLexeme)
            assertFalse(amountLexeme.contains('E', ignoreCase = true))
        }

        val transaction = gson.fromJson(TRANSACTION_RESPONSE, TransactionResponseDto::class.java)
        val budget = gson.fromJson(BUDGET_RESPONSE, BudgetResponseDto::class.java)
        assertEquals(1L, transaction.amountCents)
        assertEquals(999999999999L, budget.limitCents)
        assertEquals(0L, budget.spentCents)
    }

    @Test
    fun moneyWireRejectsRoundingExponentNegativeOverflowStringsAndInvalidSpecialValues() {
        listOf(
            "0",
            "-0.01",
            "0.001",
            "1e2",
            "10000000000.00",
            "\"1.00\"",
            "NaN",
            "Infinity",
        ).forEach { amount ->
            assertJsonRejected(TRANSACTION_RESPONSE.replace("0.01", amount), TransactionResponseDto::class.java)
        }
        listOf("-0.01", "0.001", "1e2", "10000000000.00", "\"1.00\"").forEach { limit ->
            assertJsonRejected(BUDGET_RESPONSE.replace("9999999999.99", limit), BudgetResponseDto::class.java)
        }
    }

    @Test
    fun controlledErrorsClassifyApprovedStatusesAndSanitizeServerDetails() {
        val expectations = mapOf(
            400 to ApiErrorKind.BAD_REQUEST,
            401 to ApiErrorKind.UNAUTHORIZED,
            403 to ApiErrorKind.FORBIDDEN,
            404 to ApiErrorKind.NOT_FOUND,
            409 to ApiErrorKind.CONFLICT,
            429 to ApiErrorKind.RATE_LIMITED,
            500 to ApiErrorKind.SERVER_ERROR,
            503 to ApiErrorKind.SERVER_ERROR,
        )
        expectations.forEach { (status, kind) ->
            val parsed = ApiErrorParser.parse(status, errorBody(status), if (status == 429) "17" else null)
            assertTrue(parsed is ApiErrorParseResult.Parsed)
            parsed as ApiErrorParseResult.Parsed
            assertEquals(kind, parsed.error.kind)
            if (status >= 500) assertEquals("SERVER_ERROR", parsed.error.message)
            if (status == 429) assertEquals(17L, parsed.error.retryAfterSeconds)
        }
        val invalidRetryAfter = ApiErrorParser.parse(429, errorBody(429), "+17") as ApiErrorParseResult.Parsed
        assertNull(invalidRetryAfter.error.retryAfterSeconds)
    }

    @Test
    fun malformedTruncatedOversizedUnknownAndMismatchedErrorsFailClosed() {
        val malformedBodies = listOf(
            "",
            "{",
            errorJson(400).replace("\"status\":400", "\"status\":401"),
            errorJson(400).replace("\"message\":\"safe\",", ""),
            errorJson(400).replace("\"status\":400", "\"status\":\"400\""),
            errorJson(400).replace("\"fieldErrors\":[]", "\"fieldErrors\":[],\"unknown\":true"),
            errorJson(400).replace("\"code\":\"CODE\"", "\"code\":\"CODE\",\"code\":\"OTHER\""),
            errorJson(400).replace("\"fieldErrors\":[]", "\"fieldErrors\":[{\"field\":\"email\",\"message\":\"bad\"},{\"field\":\"email\",\"message\":\"again\"}]"),
        )
        malformedBodies.forEach { body ->
            assertTrue(ApiErrorParser.parse(400, body.toResponseBody()) is ApiErrorParseResult.Rejected)
        }
        val oversized = "x".repeat(ApiErrorParser.MAX_ERROR_BODY_BYTES + 1).toResponseBody()
        assertTrue(ApiErrorParser.parse(400, oversized) is ApiErrorParseResult.Rejected)
        assertTrue(ApiErrorParser.parse(204, "not-json".toResponseBody()) is ApiErrorParseResult.NoContent)
    }

    private fun clients() = ApiClientFactory(
        isDebuggable = true,
        releaseHttpsOrigins = emptySet(),
        accessTokenProvider = { "header.payload.signature" },
    ).create(BASE_ORIGIN)

    private fun enqueueJson(status: Int, body: String) {
        server.enqueue(
            MockResponse()
                .setResponseCode(status)
                .setHeader("Content-Type", "application/json")
                .setBody(body),
        )
    }

    private fun assertJsonRejected(json: String, type: Class<*>) {
        try {
            gson.fromJson(json, type)
            fail("Invalid money wire value was accepted")
        } catch (_: JsonParseException) {
        }
    }

    private fun expectedDecimal(cents: Long): String = buildString {
        append(cents / 100)
        append('.')
        append((cents % 100).toString().padStart(2, '0'))
    }

    private fun errorBody(status: Int) = errorJson(status).toResponseBody()

    private fun errorJson(status: Int): String = """{"timestamp":"2026-08-12T00:00:00Z","status":$status,"code":"CODE","error":"Error","message":"safe","fieldErrors":[]}"""

    private companion object {
        const val LOOPBACK_PORT = 8080
        const val BASE_ORIGIN = "http://127.0.0.1:8080/"
        const val CLIENT_ID = "00000000-0000-4000-8000-000000000010"
        const val MUTATION_ID = "00000000-0000-4000-8000-000000000011"
        const val TRANSACTION_RESPONSE = """{"id":42,"bookKey":"personal","clientTransactionId":"$CLIENT_ID","amount":0.01,"categoryCode":"expense.food","categoryName":"Food","type":"EXPENSE","remark":null,"merchant":null,"date":"2026-08-12","createdAt":"2026-08-12T00:00:00Z","version":1,"lastMutationId":"$MUTATION_ID"}"""
        const val BUDGET_RESPONSE = """{"bookKey":"personal","categoryCode":"expense.food","limit":9999999999.99,"spent":0.00,"version":1,"lastMutationId":"$MUTATION_ID"}"""
        const val CATEGORY_RESPONSE = """{"code":"expense.food","name":"Food","type":"EXPENSE","icon":null}"""
    }
}
