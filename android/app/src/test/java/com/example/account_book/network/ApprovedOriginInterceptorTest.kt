package com.example.account_book.network

import com.example.account_book.network.client.ApiClientFactory
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetAddress

class ApprovedOriginInterceptorTest {
    private lateinit var server: MockWebServer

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
    fun debugAllowsOnlyFourExactLoopbackOrigins() {
        val approved = listOf(
            "http://10.0.2.2:8080/",
            "http://localhost:8080/",
            "http://127.0.0.1:8080/",
            "http://[::1]:8080/",
        )
        approved.forEach { origin ->
            assertEquals(origin, ApprovedOriginPolicy.requireApproved(origin, isDebuggable = true).toString())
            assertRejected(origin, isDebuggable = false)
        }

        listOf(
            "http://10.0.2.2/",
            "http://127.0.0.1:8081/",
            "http://192.168.1.10:8080/",
            "http://10.1.2.3:8080/",
            "http://localhost.example.invalid:8080/",
            "http://sub.localhost:8080/",
            "http://user@127.0.0.1:8080/",
            "http://127.0.0.1:8080/path",
            "http://127.0.0.1:8080/?query=value",
            "http://127.0.0.1:8080/#fragment",
        ).forEach { assertRejected(it, isDebuggable = true) }
    }

    @Test
    fun releaseDefaultsFailClosedAndExplicitTestAllowlistMatchesExactEffectiveOrigin() {
        val allowed = setOf("https://api.unit.invalid/")
        assertRejected("https://api.unit.invalid/", isDebuggable = false)
        assertEquals(
            "https://api.unit.invalid/",
            ApprovedOriginPolicy.requireApproved("https://api.unit.invalid/", false, allowed).toString(),
        )
        assertEquals(
            "https://api.unit.invalid/",
            ApprovedOriginPolicy.requireApproved("https://api.unit.invalid:443/", false, allowed).toString(),
        )
        listOf(
            "http://api.unit.invalid/",
            "https://api.unit.invalid:8443/",
            "https://other.unit.invalid/",
            "https://api.unit.invalid.evil.invalid/",
            "https://sub.api.unit.invalid/",
        ).forEach { assertRejected(it, false, allowed) }
    }

    @Test
    fun authorizedClientAddsBearerOnlyForExactApprovedOrigin() {
        val token = "header.payload.signature"
        val clients = clients(token)
        server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))

        clients.authorizedClient.newCall(Request.Builder().url(BASE_ORIGIN + "api/categories").build()).execute().use {
            assertEquals(200, it.code)
        }

        val request = server.takeRequest()
        assertEquals("Bearer " + token, request.getHeader("Authorization"))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun originMismatchFailsBeforeNetworkAndDoesNotDiscloseToken() {
        val token = "sensitive-token-marker"
        val clients = clients(token)
        val failure = checkNotNull(runCatching {
            clients.authorizedClient.newCall(
                Request.Builder().url("http://localhost:8080/api/categories").build(),
            ).execute()
        }.exceptionOrNull()) { "Origin mismatch unexpectedly reached network" }

        assertEquals("UNAPPROVED_ORIGIN", failure.message)
        assertFalse(failure.toString().contains(token))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun everyClientRejectsCallerProvidedAuthorizationBeforeNetwork() {
        val clients = clients("header.payload.signature")
        listOf(clients.publicAuthClient, clients.authorizedClient, clients.refreshClient).forEach { client ->
            val failure = checkNotNull(runCatching {
                client.newCall(
                    Request.Builder()
                        .url(BASE_ORIGIN + "probe")
                        .header("Authorization", "Basic test-value")
                        .build(),
                ).execute()
            }.exceptionOrNull()) { "Preset Authorization unexpectedly reached network" }
            assertEquals("PRESET_AUTHORIZATION_REJECTED", failure.message)
        }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun missingOrMalformedRawTokenFailsBeforeNetworkWithoutDisclosure() {
        val invalid = listOf<String?>(
            null,
            "",
            "   ",
            "already prefixed",
            "Bearer " + "already-prefixed",
            "line\nbreak",
            "tab\tvalue",
        )
        invalid.forEach { token ->
            val clients = clients(token)
            val failure = checkNotNull(runCatching {
                clients.authorizedClient.newCall(Request.Builder().url(BASE_ORIGIN + "probe").build()).execute()
            }.exceptionOrNull()) { "Invalid token unexpectedly reached network" }
            assertTrue(failure.message in setOf("ACCESS_TOKEN_REQUIRED", "INVALID_ACCESS_TOKEN"))
            if (!token.isNullOrEmpty()) assertFalse(failure.toString().contains(token))
        }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun redirectResponsesAreReturnedWithoutFollowingLocation() {
        val clients = clients("header.payload.signature")
        listOf(301, 302, 307, 308).forEach { status ->
            server.enqueue(
                MockResponse()
                    .setResponseCode(status)
                    .setHeader("Location", "http://localhost:8080/redirect-target"),
            )
            clients.authorizedClient.newCall(Request.Builder().url(BASE_ORIGIN + "redirect-source").build()).execute().use {
                assertEquals(status, it.code)
            }
        }

        assertEquals(4, server.requestCount)
        repeat(4) {
            val request = server.takeRequest()
            assertEquals("/redirect-source", request.path)
        }
    }

    private fun clients(token: String?) = ApiClientFactory(
        isDebuggable = true,
        releaseHttpsOrigins = emptySet(),
        accessTokenProvider = { token },
    ).create(BASE_ORIGIN)

    private fun assertRejected(origin: String, isDebuggable: Boolean, releaseOrigins: Set<String> = emptySet()) {
        val failure = checkNotNull(runCatching {
            ApprovedOriginPolicy.requireApproved(origin, isDebuggable, releaseOrigins)
        }.exceptionOrNull()) { "Unapproved origin was accepted" }
        assertEquals("UNAPPROVED_ORIGIN", failure.message)
    }

    private companion object {
        const val LOOPBACK_PORT = 8080
        const val BASE_ORIGIN = "http://127.0.0.1:8080/"
    }
}
