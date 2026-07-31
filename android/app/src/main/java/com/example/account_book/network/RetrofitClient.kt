package com.example.account_book.network

import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory

object RetrofitClient {
    private const val DEBUG_EMULATOR_ORIGIN = "http://10.0.2.2:8080/"

    @Volatile
    private var debugMode: Boolean? = null

    fun initialize(isDebuggable: Boolean) {
        debugMode = isDebuggable
    }

    private val okHttpClient = OkHttpClient.Builder()
        .build()

    val apiService: ApiService by lazy {
        val isDebuggable = checkNotNull(debugMode) { "NETWORK_POLICY_NOT_INITIALIZED" }
        val baseUrl = if (isDebuggable) {
            ApprovedOriginPolicy.requireApproved(DEBUG_EMULATOR_ORIGIN, isDebuggable = true)
        } else {
            throw IllegalStateException("APPROVED_HTTPS_ORIGIN_REQUIRED")
        }
        Retrofit.Builder()
            .baseUrl(baseUrl)
            .addConverterFactory(GsonConverterFactory.create())
            .client(okHttpClient)
            .build()
            .create(ApiService::class.java)
    }
}

