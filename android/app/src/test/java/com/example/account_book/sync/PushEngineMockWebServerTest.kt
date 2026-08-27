package com.example.account_book.sync

import com.example.account_book.network.controlledTestClients
import com.example.account_book.network.model.v5.CreateTransactionRequestDto
import com.google.gson.JsonParser
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetAddress
import java.util.UUID
import java.util.concurrent.TimeUnit

class PushEngineMockWebServerTest {
    private lateinit var server: MockWebServer

    @Before
    fun startServer() {
        server = MockWebServer()
        server.start(InetAddress.getByName("127.0.0.1"), 8080)
    }

    @After
    fun stopServer() {
        server.shutdown()
    }

    @Test
    fun concurrentTriggersJoinOnePushFlight() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var runs = 0
        val expected = PushBatchResult(completed = 1, conflicts = 0, retryableFailures = 0, permanentFailures = 0)
        val coordinator = SyncCoordinator {
            runs += 1
            entered.complete(Unit)
            release.await()
            expected
        }

        val login = async { coordinator.trigger(SyncTrigger.AUTHENTICATED) }
        entered.await()
        val foreground = async { coordinator.trigger(SyncTrigger.FOREGROUND) }
        val network = async { coordinator.trigger(SyncTrigger.NETWORK_RECOVERED) }
        val localWrite = async { coordinator.trigger(SyncTrigger.LOCAL_WRITE) }
        release.complete(Unit)

        assertSame(expected, login.await())
        assertSame(expected, foreground.await())
        assertSame(expected, network.await())
        assertSame(expected, localWrite.await())
        assertEquals(1, runs)
    }

    @Test
    fun lostCreateResponseReplaysTheSameAuthorizedMutationWithoutClientRetry() = runBlocking {
        val clients = controlledTestClients("task20-controlled-access-marker")
        val request = CreateTransactionRequestDto(
            bookKey = "personal",
            clientTransactionId = UUID.fromString(CLIENT_ID),
            mutationId = UUID.fromString(MUTATION_ID),
            amountCents = 12345L,
            categoryCode = "expense.food",
            remark = null,
            merchant = "merchant",
            date = "2026-08-27",
        )
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
        server.enqueue(
            MockResponse()
                .setResponseCode(201)
                .setHeader("Content-Type", "application/json")
                .setBody(RESPONSE),
        )

        val first = runCatching { clients.businessApi.createTransaction(request) }
        val second = clients.businessApi.createTransaction(request)

        assertTrue(first.isFailure)
        assertEquals(201, second.code())
        val recorded = listOf(
            requireNotNull(server.takeRequest(1, TimeUnit.SECONDS)),
            requireNotNull(server.takeRequest(1, TimeUnit.SECONDS)),
        )
        val bodies = recorded.map { JsonParser.parseString(it.body.readUtf8()).asJsonObject }
        assertEquals(listOf(MUTATION_ID, MUTATION_ID), bodies.map { it["mutationId"].asString })
        assertEquals(listOf(CLIENT_ID, CLIENT_ID), bodies.map { it["clientTransactionId"].asString })
        assertEquals(listOf("POST", "POST"), recorded.map { it.method })
        assertTrue(recorded.all { it.path == "/api/transactions" })
        assertTrue(recorded.all { it.getHeader("Authorization")?.startsWith("Bearer ") == true })
        assertFalse(recorded.any { it.getHeader("Authorization").orEmpty().contains(USER_ID) })
        clients.close()
    }

    @Test
    fun resultAndCoordinatorStringsExposeNoTriggerOrRequestMaterial() {
        val result = PushBatchResult(1, 1, 1, 1)
        val coordinator = SyncCoordinator { result }
        listOf(result.toString(), coordinator.toString()).forEach { rendered ->
            assertFalse(rendered.contains(USER_ID))
            assertFalse(rendered.contains(MUTATION_ID))
            assertFalse(rendered.contains("task20-controlled-access-marker"))
        }
    }

    private companion object {
        const val USER_ID = "00000000-0000-4000-8000-000000000131"
        const val CLIENT_ID = "00000000-0000-4000-8000-000000000511"
        const val MUTATION_ID = "00000000-0000-4000-8000-000000000512"
        const val RESPONSE = """{"id":42,"bookKey":"personal","clientTransactionId":"$CLIENT_ID","amount":123.45,"categoryCode":"expense.food","categoryName":"Food","type":"EXPENSE","remark":null,"merchant":"merchant","date":"2026-08-27","createdAt":"2026-08-27T00:00:00Z","version":1,"lastMutationId":"$MUTATION_ID"}"""
    }
}
