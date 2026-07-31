package com.example.account_book

import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Test

class TestDependencySmokeTest {
    @Test
    fun coroutineTestAndMockWebServerAreAvailable() = runTest {
        val server = MockWebServer()
        try {
            server.enqueue(MockResponse().setResponseCode(200).setBody("task-08-ok"))
            server.start()

            val response = server.url("/dependency-smoke").toUrl().readText()

            assertEquals("task-08-ok", response)
            assertEquals("/dependency-smoke", server.takeRequest().path)
        } finally {
            server.shutdown()
        }
    }
}
