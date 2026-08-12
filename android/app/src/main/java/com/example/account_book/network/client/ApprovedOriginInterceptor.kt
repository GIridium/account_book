package com.example.account_book.network.client

import com.example.account_book.network.ApprovedOriginPolicy
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException

internal class ApprovedOriginInterceptor(
    private val approvedOrigin: HttpUrl,
    private val authorizationMode: AuthorizationMode,
    private val accessTokenProvider: () -> String?,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (request.header(AUTHORIZATION) != null) fail("PRESET_AUTHORIZATION_REJECTED")
        if (!ApprovedOriginPolicy.isSameOrigin(approvedOrigin, request.url)) fail("UNAPPROVED_ORIGIN")

        if (authorizationMode == AuthorizationMode.NONE) return chain.proceed(request)

        val token = accessTokenProvider() ?: fail("ACCESS_TOKEN_REQUIRED")
        if (!token.isValidRawToken()) fail("INVALID_ACCESS_TOKEN")
        return chain.proceed(
            request.newBuilder()
                .header(AUTHORIZATION, "Bearer $token")
                .build(),
        )
    }

    private fun String.isValidRawToken(): Boolean =
        isNotBlank() &&
            !startsWith("Bearer ", ignoreCase = true) &&
            none { character -> character.isWhitespace() || character.isISOControl() }

    private fun fail(message: String): Nothing = throw IOException(message)

    internal enum class AuthorizationMode {
        NONE,
        ACCESS_TOKEN,
    }

    private companion object {
        const val AUTHORIZATION = "Authorization"
    }
}
