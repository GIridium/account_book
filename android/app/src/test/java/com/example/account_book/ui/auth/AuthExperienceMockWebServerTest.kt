package com.example.account_book.ui.auth

import com.example.account_book.network.api.PublicAuthApi
import com.example.account_book.network.model.v5.ForgotPasswordRequestDto
import com.google.gson.GsonBuilder
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit

class AuthExperienceMockWebServerTest {
    @Test
    fun forgotPasswordKeepsRetryAfterInTheHeaderAndUsesTheExistingEndpoint() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(429).addHeader("Retry-After", "121"))
            val api = Retrofit.Builder()
                .baseUrl(server.url("/"))
                .addConverterFactory(GsonConverterFactory.create(GsonBuilder().create()))
                .build()
                .create(PublicAuthApi::class.java)

            val response = api.forgotPassword(ForgotPasswordRequestDto("recovery@example.invalid"))

            assertEquals(429, response.code())
            assertEquals("121", response.headers()["Retry-After"])
            assertEquals("/api/auth/forgot-password", server.takeRequest().path)
        }
    }

    @Test
    fun forgotPasswordKeepsServerFailureOpaqueAndDoesNotInferRetryFromTheBody(): Unit = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse()
                    .setResponseCode(503)
                    .setHeader("Content-Type", "application/json")
                    .setBody("""{"message":"account-exists retry in 999 seconds"}"""),
            )
            val api = api(server)

            val response = api.forgotPassword(ForgotPasswordRequestDto("recovery@example.invalid"))

            assertEquals(503, response.code())
            assertEquals(null, response.headers()["Retry-After"])
            assertEquals("/api/auth/forgot-password", server.takeRequest().path)
            response.errorBody()?.close()
        }
    }

    @Test
    fun truncatedAcceptedResponseFailsInsteadOfPublishingAParsedResult() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse()
                    .setResponseCode(202)
                    .setHeader("Content-Type", "application/json")
                    .setBody("""{"message":"incomplete"""")
                    .setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY),
            )

            val result = runCatching {
                api(server).forgotPassword(ForgotPasswordRequestDto("recovery@example.invalid"))
            }

            assertTrue(result.isFailure)
        }
    }

    @Test
    fun networkFailureIsObservableAndCannotBecomeAnAcceptedResponse() = runBlocking {
        val server = MockWebServer()
        server.start()
        val api = api(server)
        server.shutdown()

        val result = runCatching {
            api.forgotPassword(ForgotPasswordRequestDto("recovery@example.invalid"))
        }

        assertTrue(result.isFailure)
    }

    private fun api(server: MockWebServer): PublicAuthApi = Retrofit.Builder()
        .baseUrl(server.url("/"))
        .client(
            OkHttpClient.Builder()
                .connectTimeout(1, TimeUnit.SECONDS)
                .readTimeout(1, TimeUnit.SECONDS)
                .writeTimeout(1, TimeUnit.SECONDS)
                .build(),
        )
        .addConverterFactory(GsonConverterFactory.create(GsonBuilder().create()))
        .build()
        .create(PublicAuthApi::class.java)
}
