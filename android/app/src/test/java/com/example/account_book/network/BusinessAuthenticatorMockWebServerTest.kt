package com.example.account_book.network

import com.example.account_book.auth.AccessSession
import com.example.account_book.auth.TokenCoordinator
import com.example.account_book.network.client.ApiClientFactory
import com.example.account_book.network.client.ControlledApiClients
import com.example.account_book.security.RefreshCredential
import com.example.account_book.security.RefreshCredentialStore
import com.example.account_book.security.SecurityStorageError
import com.example.account_book.security.SecurityStorageException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Request
import okhttp3.Response
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.security.MessageDigest
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class BusinessAuthenticatorMockWebServerTest {
    private lateinit var server: MockWebServer
    private val clientsToClose = mutableListOf<ControlledApiClients>()

    @Before
    fun startServer() {
        server = MockWebServer()
        server.start(InetAddress.getByName("127.0.0.1"), LOOPBACK_PORT)
    }

    @After
    fun stopServer() {
        clientsToClose.forEach(ControlledApiClients::close)
        server.shutdown()
    }

    @Test
    fun fiftyConcurrent401sShareOneRefreshAndEveryBusinessRequestSendsAtMostTwice() {
        val fixture = fixture(USER_A, ACCESS_A, REFRESH_A)
        val oldRequestsArrived = CountDownLatch(50)
        val refreshCalls = AtomicInteger()
        val counts = Collections.synchronizedMap(mutableMapOf<String, Int>())
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path == "/api/auth/refresh" -> {
                    refreshCalls.incrementAndGet()
                    json(200, success(USER_A, ACCESS_A_NEW, REFRESH_A_NEW, SESSION_A_NEW))
                }
                request.path?.startsWith("/probe?id=") == true -> {
                    val id = requireNotNull(request.requestUrl?.queryParameter("id"))
                    counts.compute(id) { _, count -> (count ?: 0) + 1 }
                    if (request.getHeader(AUTHORIZATION) == "Bearer $ACCESS_A") {
                        oldRequestsArrived.countDown()
                        check(oldRequestsArrived.await(10, TimeUnit.SECONDS))
                        MockResponse().setResponseCode(401)
                    } else {
                        assertEquals("Bearer $ACCESS_A_NEW", request.getHeader(AUTHORIZATION))
                        MockResponse().setResponseCode(200)
                    }
                }
                else -> MockResponse().setResponseCode(500)
            }
        }
        fixture.clients.authorizedClient.dispatcher.maxRequests = 64
        fixture.clients.authorizedClient.dispatcher.maxRequestsPerHost = 64
        val completed = CountDownLatch(50)
        val statuses = Collections.synchronizedList(mutableListOf<Int>())

        repeat(50) { index ->
            fixture.clients.authorizedClient.newCall(request("probe?id=$index")).enqueue(object : Callback {
                override fun onFailure(call: Call, failure: IOException) {
                    completed.countDown()
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { statuses += it.code }
                    completed.countDown()
                }
            })
        }

        assertTrue("Concurrent business calls did not finish", completed.await(20, TimeUnit.SECONDS))
        assertEquals(List(50) { 200 }, statuses.sorted())
        assertEquals(1, refreshCalls.get())
        assertEquals(50, counts.size)
        assertTrue(counts.values.all { it == 2 })
        assertEquals(REFRESH_A_NEW, fixture.store.tokenString(USER_A))
        assertEquals(ACCESS_A_NEW, fixture.coordinator.authorizationSnapshot()?.accessToken())
    }

    @Test
    fun delayedA401AfterSwitchToBHasNoRefreshNoReplayAndNeverCarriesBToken() {
        val fixture = fixture(USER_A, ACCESS_A, REFRESH_A)
        val requestArrived = CountDownLatch(1)
        val release = CountDownLatch(1)
        val seenHeaders = Collections.synchronizedList(mutableListOf<String?>())
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                seenHeaders += request.getHeader(AUTHORIZATION)
                requestArrived.countDown()
                check(release.await(10, TimeUnit.SECONDS))
                return MockResponse().setResponseCode(401)
            }
        }
        val completed = CountDownLatch(1)
        var finalStatus = -1
        fixture.clients.authorizedClient.newCall(request("probe-a")).enqueue(callback(completed) { finalStatus = it })
        assertTrue(requestArrived.await(5, TimeUnit.SECONDS))

        fixture.coordinator.replaceSession(session(USER_B, ACCESS_B, SESSION_B))
        fixture.store.seed(USER_B, REFRESH_B)
        release.countDown()

        assertTrue(completed.await(10, TimeUnit.SECONDS))
        assertEquals(401, finalStatus)
        assertEquals(listOf("Bearer $ACCESS_A"), seenHeaders)
        assertFalse(seenHeaders.filterNotNull().any { it.contains(ACCESS_B) })
        assertEquals(REFRESH_B, fixture.store.tokenString(USER_B))
    }

    @Test
    fun credentialSwitchDuringARefreshCannotOverwriteOrInvalidateB() {
        val fixture = fixture(USER_A, ACCESS_A, REFRESH_A)
        val refreshArrived = CountDownLatch(1)
        val releaseRefresh = CountDownLatch(1)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/probe" -> MockResponse().setResponseCode(401)
                "/api/auth/refresh" -> {
                    refreshArrived.countDown()
                    check(releaseRefresh.await(10, TimeUnit.SECONDS))
                    json(200, success(USER_A, ACCESS_A_NEW, REFRESH_A_NEW, SESSION_A_NEW))
                }
                else -> MockResponse().setResponseCode(500)
            }
        }
        val completed = CountDownLatch(1)
        var finalStatus = -1
        fixture.clients.authorizedClient.newCall(request("probe")).enqueue(callback(completed) { finalStatus = it })
        assertTrue(refreshArrived.await(5, TimeUnit.SECONDS))

        fixture.coordinator.replaceSession(session(USER_B, ACCESS_B, SESSION_B))
        fixture.store.seed(USER_B, REFRESH_B)
        releaseRefresh.countDown()

        assertTrue(completed.await(10, TimeUnit.SECONDS))
        assertEquals(401, finalStatus)
        assertEquals(REFRESH_B, fixture.store.tokenString(USER_B))
        assertEquals(USER_B, fixture.coordinator.authorizationSnapshot()?.canonicalUserId)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun sameUserNewCredentialWrittenBeforeOldFailureCleanupIsPreserved() {
        val fixture = fixture(USER_A, ACCESS_A, REFRESH_A)
        fixture.store.beforeConditionalInvalidation = {
            fixture.coordinator.replaceSession(session(USER_A, ACCESS_A_NEW, SESSION_A_NEW))
            fixture.store.seed(USER_A, REFRESH_A_LATEST)
        }
        server.enqueue(MockResponse().setResponseCode(401))
        server.enqueue(MockResponse().setResponseCode(401))

        fixture.clients.authorizedClient.newCall(request("probe")).execute().use { response ->
            assertEquals(401, response.code)
        }

        assertTrue(fixture.store.tokenMatches(USER_A, REFRESH_A_LATEST))
        assertTrue(accessTokenMatches(fixture.coordinator, ACCESS_A_NEW))
        assertEquals(2, server.requestCount)
    }

    @Test
    fun sameUserNewCredentialWrittenAfterRotateBeforeSessionPublicationIsPreserved() {
        val fixture = fixture(USER_A, ACCESS_A, REFRESH_A)
        fixture.store.afterSuccessfulRotate = {
            fixture.coordinator.replaceSession(session(USER_A, ACCESS_A_LATEST, SESSION_A_LATEST))
            fixture.store.seed(USER_A, REFRESH_A_LATEST)
        }
        server.enqueue(MockResponse().setResponseCode(401))
        server.enqueue(json(200, success(USER_A, ACCESS_A_NEW, REFRESH_A_NEW, SESSION_A_NEW)))

        fixture.clients.authorizedClient.newCall(request("probe")).execute().use { response ->
            assertEquals(401, response.code)
        }

        assertTrue(fixture.store.tokenMatches(USER_A, REFRESH_A_LATEST))
        assertTrue(accessTokenMatches(fixture.coordinator, ACCESS_A_LATEST))
        assertEquals(2, server.requestCount)
    }

    @Test
    fun advancedGenerationReplaysWithCurrentTokenWithoutAnotherRefresh() {
        val fixture = fixture(USER_A, ACCESS_A, REFRESH_A)
        val oldRequestArrived = CountDownLatch(1)
        val releaseOldResponse = CountDownLatch(1)
        val refreshCalls = AtomicInteger()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path == "/api/auth/refresh" -> {
                    refreshCalls.incrementAndGet()
                    MockResponse().setResponseCode(500)
                }
                request.getHeader(AUTHORIZATION) == "Bearer $ACCESS_A" -> {
                    oldRequestArrived.countDown()
                    check(releaseOldResponse.await(10, TimeUnit.SECONDS))
                    MockResponse().setResponseCode(401)
                }
                else -> {
                    assertEquals("Bearer $ACCESS_A_NEW", request.getHeader(AUTHORIZATION))
                    MockResponse().setResponseCode(200)
                }
            }
        }
        val completed = CountDownLatch(1)
        var finalStatus = -1
        fixture.clients.authorizedClient.newCall(request("probe")).enqueue(callback(completed) { finalStatus = it })
        assertTrue(oldRequestArrived.await(5, TimeUnit.SECONDS))
        val oldTag = requireNotNull(fixture.coordinator.authorizationSnapshot()).requestTag()
        assertTrue(fixture.coordinator.publishRefresh(oldTag, session(USER_A, ACCESS_A_NEW, SESSION_A_NEW)) != null)
        releaseOldResponse.countDown()

        assertTrue(completed.await(10, TimeUnit.SECONDS))
        assertEquals(200, finalStatus)
        assertEquals(0, refreshCalls.get())
        assertEquals(2, server.requestCount)
    }

    @Test
    fun replayed401StopsWithoutRecursiveRefreshOrThirdBusinessSend() {
        val fixture = fixture(USER_A, ACCESS_A, REFRESH_A)
        server.enqueue(MockResponse().setResponseCode(401))
        server.enqueue(json(200, success(USER_A, ACCESS_A_NEW, REFRESH_A_NEW, SESSION_A_NEW)))
        server.enqueue(MockResponse().setResponseCode(401))

        fixture.clients.authorizedClient.newCall(request("probe")).execute().use { response ->
            assertEquals(401, response.code)
        }

        val requests = List(3) { requireNotNull(server.takeRequest(2, TimeUnit.SECONDS)) }
        assertEquals(listOf("/probe", "/api/auth/refresh", "/probe"), requests.map { it.path })
        assertEquals("Bearer $ACCESS_A", requests[0].getHeader(AUTHORIZATION))
        assertNull(requests[1].getHeader(AUTHORIZATION))
        assertEquals("Bearer $ACCESS_A_NEW", requests[2].getHeader(AUTHORIZATION))
        assertEquals(3, server.requestCount)
    }

    @Test
    fun untrustedSuccessBodiesFailClosedWithoutPublishingOrReusingOldCredential() {
        val invalidBodies = listOf(
            success(USER_A, ACCESS_A_NEW, REFRESH_A_NEW, SESSION_A_NEW).replace("\"accessToken\":\"$ACCESS_A_NEW\",", ""),
            success(USER_A, ACCESS_A_NEW, REFRESH_A_NEW, SESSION_A_NEW).replace("\"Bearer\"", "\"bearer\""),
            success(USER_B, ACCESS_A_NEW, REFRESH_A_NEW, SESSION_A_NEW),
            success(USER_A, ACCESS_A_NEW, REFRESH_A_NEW, SESSION_A_NEW).replace("\"ACTIVE\"", "\"DISABLED\""),
            success(USER_A, ACCESS_A_NEW, REFRESH_A, SESSION_A_NEW),
            success(USER_A, "invalid token", REFRESH_A_NEW, SESSION_A_NEW),
            success(USER_A, ACCESS_A_NEW, REFRESH_A_NEW, SESSION_A_NEW).replace("\"accessTokenExpiresInSeconds\":900", "\"accessTokenExpiresInSeconds\":0"),
            success(USER_A, ACCESS_A_NEW, REFRESH_A_NEW, SESSION_A_NEW).replace("\"refreshTokenExpiresInSeconds\":2592000", "\"refreshTokenExpiresInSeconds\":0"),
            success(USER_A, ACCESS_A_NEW, REFRESH_A_NEW, "not-a-uuid"),
            "{",
        )

        invalidBodies.forEach { body ->
            val fixture = fixture(USER_A, ACCESS_A, REFRESH_A)
            server.enqueue(MockResponse().setResponseCode(401))
            server.enqueue(json(200, body))
            fixture.clients.authorizedClient.newCall(request("probe")).execute().use { response ->
                assertEquals(401, response.code)
            }
            assertNull(fixture.coordinator.authorizationSnapshot())
            assertNull(fixture.store.tokenString(USER_A))
            repeat(2) { assertTrue(server.takeRequest(2, TimeUnit.SECONDS) != null) }
        }
    }

    @Test
    fun refresh401AndLostResponseRequireReauthenticationWithoutRecursiveRefresh() {
        listOf(
            MockResponse().setResponseCode(401).setBody("{\"code\":\"AUTH_REAUTHENTICATION_REQUIRED\"}"),
            json(200, success(USER_A, ACCESS_A_NEW, REFRESH_A_NEW, SESSION_A_NEW))
                .setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY),
        ).forEach { refreshResponse ->
            val fixture = fixture(USER_A, ACCESS_A, REFRESH_A)
            server.enqueue(MockResponse().setResponseCode(401))
            server.enqueue(refreshResponse)
            fixture.clients.authorizedClient.newCall(request("probe")).execute().use { response ->
                assertEquals(401, response.code)
            }
            assertNull(fixture.coordinator.authorizationSnapshot())
            assertNull(fixture.store.tokenString(USER_A))
            repeat(2) { assertTrue(server.takeRequest(2, TimeUnit.SECONDS) != null) }
        }
    }

    @Test
    fun uncertainPersistenceRequiresReauthenticationWhile429PreservesMatchingRefreshOnly() {
        val uncertain = fixture(USER_A, ACCESS_A, REFRESH_A)
        uncertain.store.rotateFailure = SecurityStorageException(SecurityStorageError.PUBLISH_UNCERTAIN)
        server.enqueue(MockResponse().setResponseCode(401))
        server.enqueue(json(200, success(USER_A, ACCESS_A_NEW, REFRESH_A_NEW, SESSION_A_NEW)))
        uncertain.clients.authorizedClient.newCall(request("probe")).execute().use { assertEquals(401, it.code) }
        assertNull(uncertain.coordinator.authorizationSnapshot())
        assertNull(uncertain.store.tokenString(USER_A))
        repeat(2) { assertTrue(server.takeRequest(2, TimeUnit.SECONDS) != null) }

        val rateLimited = fixture(USER_A, ACCESS_A, REFRESH_A)
        server.enqueue(MockResponse().setResponseCode(401))
        server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "17"))
        rateLimited.clients.authorizedClient.newCall(request("probe")).execute().use { assertEquals(401, it.code) }
        assertNull(rateLimited.coordinator.authorizationSnapshot())
        assertEquals(REFRESH_A, rateLimited.store.tokenString(USER_A))
        repeat(2) { assertTrue(server.takeRequest(2, TimeUnit.SECONDS) != null) }
    }

    @Test
    fun destroyingRefreshScopeDuringUnknownRefreshOutcomeRequiresReauthentication() {
        val fixture = fixture(USER_A, ACCESS_A, REFRESH_A)
        val refreshArrived = CountDownLatch(1)
        val releaseRefresh = CountDownLatch(1)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/probe" -> MockResponse().setResponseCode(401)
                "/api/auth/refresh" -> {
                    refreshArrived.countDown()
                    check(releaseRefresh.await(10, TimeUnit.SECONDS))
                    json(200, success(USER_A, ACCESS_A_NEW, REFRESH_A_NEW, SESSION_A_NEW))
                }
                else -> MockResponse().setResponseCode(500)
            }
        }
        val completed = CountDownLatch(1)
        var finalStatus = -1
        fixture.clients.authorizedClient.newCall(request("probe")).enqueue(callback(completed) { finalStatus = it })
        assertTrue(refreshArrived.await(5, TimeUnit.SECONDS))

        fixture.clients.close()
        releaseRefresh.countDown()

        assertTrue(completed.await(10, TimeUnit.SECONDS))
        assertEquals(401, finalStatus)
        assertNull(fixture.coordinator.authorizationSnapshot())
        assertNull(fixture.store.tokenString(USER_A))
        assertEquals(2, server.requestCount)
    }

    private fun fixture(userId: String, accessToken: String, refreshToken: String): Fixture {
        val coordinator = TokenCoordinator().apply { replaceSession(session(userId, accessToken, SESSION_A)) }
        val store = FakeRefreshCredentialStore().apply { seed(userId, refreshToken) }
        val clients = ApiClientFactory(
            isDebuggable = true,
            releaseHttpsOrigins = emptySet(),
            tokenCoordinator = coordinator,
            credentialStore = store,
            refreshScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
        ).create(BASE_ORIGIN)
        clientsToClose += clients
        return Fixture(coordinator, store, clients)
    }

    private fun session(userId: String, accessToken: String, sessionId: String): AccessSession = AccessSession.create(
        canonicalUserId = userId,
        accessToken = accessToken,
        generation = 0,
        sessionId = sessionId,
        accessTokenExpiresInSeconds = 900,
        refreshTokenExpiresInSeconds = 2_592_000,
    )

    private fun accessTokenMatches(coordinator: TokenCoordinator, expectedToken: String): Boolean {
        val snapshot = coordinator.authorizationSnapshot() ?: return false
        val actualBytes = snapshot.accessToken().toByteArray()
        val expectedBytes = expectedToken.toByteArray()
        return try {
            MessageDigest.isEqual(actualBytes, expectedBytes)
        } finally {
            actualBytes.fill(0)
            expectedBytes.fill(0)
        }
    }

    private fun request(path: String): Request = Request.Builder().url(BASE_ORIGIN + path).build()

    private fun callback(completed: CountDownLatch, receiveStatus: (Int) -> Unit): Callback = object : Callback {
        override fun onFailure(call: Call, failure: IOException) {
            completed.countDown()
        }

        override fun onResponse(call: Call, response: Response) {
            response.use { receiveStatus(it.code) }
            completed.countDown()
        }
    }

    private fun json(status: Int, body: String): MockResponse = MockResponse()
        .setResponseCode(status)
        .setHeader("Content-Type", "application/json")
        .setBody(body)

    private fun success(
        userId: String,
        accessToken: String,
        refreshToken: String,
        sessionId: String,
    ): String = """{"tokenType":"Bearer","accessToken":"$accessToken","accessTokenExpiresInSeconds":900,"refreshToken":"$refreshToken","refreshTokenExpiresInSeconds":2592000,"sessionId":"$sessionId","user":{"id":"$userId","username":"user","email":"user@example.invalid","nickname":null,"accountStatus":"ACTIVE","emailVerifiedAt":"2026-08-12T00:00:00Z"}}"""

    private data class Fixture(
        val coordinator: TokenCoordinator,
        val store: FakeRefreshCredentialStore,
        val clients: ControlledApiClients,
    )

    private companion object {
        const val LOOPBACK_PORT = 8080
        const val BASE_ORIGIN = "http://127.0.0.1:8080/"
        const val AUTHORIZATION = "Authorization"
        const val USER_A = "00000000-0000-4000-8000-000000000161"
        const val USER_B = "00000000-0000-4000-8000-000000000162"
        const val SESSION_A = "00000000-0000-4000-8000-000000000163"
        const val SESSION_A_NEW = "00000000-0000-4000-8000-000000000164"
        const val SESSION_B = "00000000-0000-4000-8000-000000000165"
        const val SESSION_A_LATEST = "00000000-0000-4000-8000-000000000166"
        const val ACCESS_A = "task14-network-access-a"
        const val ACCESS_A_NEW = "task14-network-access-a-new"
        const val ACCESS_A_LATEST = "task14-network-access-a-latest"
        const val ACCESS_B = "task14-network-access-b"
        const val REFRESH_A = "task14-network-refresh-a"
        const val REFRESH_A_NEW = "task14-network-refresh-a-new"
        const val REFRESH_A_LATEST = "task14-network-refresh-a-latest"
        const val REFRESH_B = "task14-network-refresh-b"
    }
}

private class FakeRefreshCredentialStore : RefreshCredentialStore {
    private var owner: String? = null
    private var token: ByteArray? = null
    var rotateFailure: Exception? = null
    var afterSuccessfulRotate: (() -> Unit)? = null
    var beforeConditionalInvalidation: (() -> Unit)? = null

    @Synchronized
    fun seed(userId: String, refreshToken: String) {
        token?.fill(0)
        owner = userId
        token = refreshToken.toByteArray()
    }

    @Synchronized
    fun tokenString(expectedUserId: String): String? =
        if (owner == expectedUserId) token?.toString(Charsets.UTF_8) else null

    @Synchronized
    fun tokenMatches(expectedUserId: String, expectedToken: String): Boolean {
        val current = token ?: return false
        val expectedBytes = expectedToken.toByteArray()
        return try {
            owner == expectedUserId && MessageDigest.isEqual(current, expectedBytes)
        } finally {
            expectedBytes.fill(0)
        }
    }

    @Synchronized
    override fun read(expectedUserId: String): RefreshCredential? =
        if (owner == expectedUserId) token?.let { RefreshCredential.create(expectedUserId, it) } else null

    @Synchronized
    override fun compareAndRotate(
        expectedUserId: String,
        expectedRefreshToken: ByteArray,
        newRefreshToken: ByteArray,
    ): Boolean {
        rotateFailure?.let { throw it }
        val current = token ?: return false
        if (owner != expectedUserId || !MessageDigest.isEqual(current, expectedRefreshToken)) return false
        current.fill(0)
        token = newRefreshToken.copyOf()
        afterSuccessfulRotate?.invoke()
        return true
    }

    @Synchronized
    override fun invalidateIfMatches(expectedUserId: String, expectedRefreshToken: ByteArray): Boolean {
        beforeConditionalInvalidation?.also {
            beforeConditionalInvalidation = null
            it.invoke()
        }
        val current = token ?: return false
        if (owner != expectedUserId || !MessageDigest.isEqual(current, expectedRefreshToken)) return false
        token?.fill(0)
        token = null
        owner = null
        return true
    }

    @Synchronized
    fun assertToken(expected: ByteArray) {
        assertArrayEquals(expected, token)
    }
}
