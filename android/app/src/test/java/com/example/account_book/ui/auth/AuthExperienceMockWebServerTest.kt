package com.example.account_book.ui.auth

import com.example.account_book.network.api.PublicAuthApi
import com.example.account_book.network.model.v5.ForgotPasswordRequestDto
import com.google.gson.GsonBuilder
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory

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
}
