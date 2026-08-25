package com.example.account_book.network

import com.example.account_book.data.user.CategoryCatalogValidator
import com.example.account_book.network.api.BusinessApi
import com.google.gson.GsonBuilder
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory

class CategoryWireContractMockWebServerTest {
    @Test fun categoryWireUsesExactEndpointAndFourFieldContract() = runBlocking {
        val server = MockWebServer(); server.start()
        try {
            server.enqueue(MockResponse().setResponseCode(200).setBody("""[{"code":"expense.food","name":"Food","type":"EXPENSE","icon":null}]"""))
            val api = Retrofit.Builder().baseUrl(server.url("/")).addConverterFactory(GsonConverterFactory.create(GsonBuilder().create())).build().create(BusinessApi::class.java)
            val body = requireNotNull(api.getCategories().body())
            assertEquals("/api/categories", server.takeRequest().path)
            assertEquals("expense.food", CategoryCatalogValidator.validate(body).single().code)
        } finally { server.shutdown() }
    }
}
