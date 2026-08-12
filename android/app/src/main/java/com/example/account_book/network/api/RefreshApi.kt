package com.example.account_book.network.api

import com.example.account_book.network.model.v5.AuthTokenResponseDto
import com.example.account_book.network.model.v5.RefreshRequestDto
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.POST

interface RefreshApi {
    @POST("api/auth/refresh")
    suspend fun refresh(@Body request: RefreshRequestDto): Response<AuthTokenResponseDto>
}
