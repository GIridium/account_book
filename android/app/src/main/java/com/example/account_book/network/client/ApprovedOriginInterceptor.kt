package com.example.account_book.network.client

import com.example.account_book.auth.AccessSession
import com.example.account_book.auth.RequestAuthenticationTag
import com.example.account_book.auth.TokenCoordinator
import com.example.account_book.network.ApprovedOriginPolicy
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException

internal class ApprovedOriginInterceptor(
    private val approvedOrigin: HttpUrl,
    private val authorizationMode: AuthorizationMode,
    private val tokenCoordinator: TokenCoordinator?,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (request.header(AUTHORIZATION) != null) fail("PRESET_AUTHORIZATION_REJECTED")
        if (!ApprovedOriginPolicy.isSameOrigin(approvedOrigin, request.url)) fail("UNAPPROVED_ORIGIN")

        if (authorizationMode == AuthorizationMode.NONE) return chain.proceed(request)

        val snapshot = tokenCoordinator?.authorizationSnapshot() ?: fail("ACCESS_TOKEN_REQUIRED")
        val token = snapshot.accessToken()
        if (!token.isValidRawToken()) fail("INVALID_ACCESS_TOKEN")
        val requestTag = snapshot.requestTag()
        return chain.proceed(
            request.newBuilder()
                .header(AUTHORIZATION, "Bearer $token")
                .tag(RequestAuthenticationTag::class.java, requestTag)
                .build(),
        )
    }

    private fun String.isValidRawToken(): Boolean {
        val bytes = toByteArray(Charsets.UTF_8)
        return try {
            isNotBlank() &&
                bytes.size <= AccessSession.MAX_TOKEN_BYTES &&
                !startsWith("Bearer ", ignoreCase = true) &&
                none { character -> character.isWhitespace() || character.isISOControl() }
        } finally {
            bytes.fill(0)
        }
    }

    private fun fail(message: String): Nothing = throw IOException(message)

    internal enum class AuthorizationMode {
        NONE,
        ACCESS_TOKEN,
    }

    private companion object {
        const val AUTHORIZATION = "Authorization"
    }
}
