package com.example.account_book.network

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal object ApprovedOriginPolicy {
    private val debugLoopbackOrigins = setOf(
        "http://10.0.2.2:8080/",
        "http://localhost:8080/",
        "http://127.0.0.1:8080/",
        "http://[::1]:8080/",
    )

    fun requireApproved(origin: String, isDebuggable: Boolean): HttpUrl {
        val parsed = origin.toHttpUrlOrNull() ?: reject()
        val isOriginOnly = parsed.encodedUsername.isEmpty() &&
            parsed.encodedPassword.isEmpty() &&
            parsed.encodedPath == "/" &&
            parsed.query == null &&
            parsed.fragment == null

        if (!isOriginOnly) reject()

        if (parsed.scheme == "https" && parsed.port == 443) return parsed
        if (isDebuggable && origin in debugLoopbackOrigins) return parsed
        reject()
    }

    private fun reject(): Nothing = throw IllegalArgumentException("UNAPPROVED_ORIGIN")
}
