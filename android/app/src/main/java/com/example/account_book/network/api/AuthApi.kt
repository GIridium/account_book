package com.example.account_book.network.api

import com.example.account_book.network.model.v5.AuthTokenResponseDto
import com.example.account_book.network.model.v5.ChangePasswordRequestDto
import com.example.account_book.network.model.v5.ForgotPasswordRequestDto
import com.example.account_book.network.model.v5.GenericAcceptedResponseDto
import com.example.account_book.network.model.v5.LoginRequestDto
import com.example.account_book.network.model.v5.RegisterRequestDto
import com.example.account_book.network.model.v5.ResendVerificationRequestDto
import com.example.account_book.network.model.v5.ResetPasswordRequestDto
import com.example.account_book.network.model.v5.UserResponseDto
import com.example.account_book.network.model.v5.VerifyEmailRequestDto
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST

interface PublicAuthApi {
    @POST("api/auth/register")
    suspend fun register(@Body request: RegisterRequestDto): Response<UserResponseDto>

    @POST("api/auth/verify-email")
    suspend fun verifyEmail(@Body request: VerifyEmailRequestDto): Response<AuthTokenResponseDto>

    @POST("api/auth/resend-verification")
    suspend fun resendVerification(@Body request: ResendVerificationRequestDto): Response<GenericAcceptedResponseDto>

    @POST("api/auth/login")
    suspend fun login(@Body request: LoginRequestDto): Response<AuthTokenResponseDto>

    @POST("api/auth/forgot-password")
    suspend fun forgotPassword(@Body request: ForgotPasswordRequestDto): Response<GenericAcceptedResponseDto>

    @POST("api/auth/reset-password")
    suspend fun resetPassword(@Body request: ResetPasswordRequestDto): Response<Unit>
}

interface ProtectedAuthApi {
    @GET("api/auth/me")
    suspend fun me(): Response<UserResponseDto>

    @POST("api/auth/logout")
    suspend fun logout(): Response<Unit>

    @POST("api/auth/logout-all")
    suspend fun logoutAll(): Response<Unit>

    @POST("api/auth/change-password")
    suspend fun changePassword(@Body request: ChangePasswordRequestDto): Response<AuthTokenResponseDto>
}
