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

    fun requireApproved(
        origin: String,
        isDebuggable: Boolean,
        releaseHttpsOrigins: Set<String> = emptySet(),
    ): HttpUrl {
        val parsed = parseOriginOnly(origin)
        val approvedReleaseOrigins = releaseHttpsOrigins.mapTo(mutableSetOf()) { configuredOrigin ->
            val configured = parseOriginOnly(configuredOrigin)
            if (configured.scheme != "https") reject()
            configured.originKey()
        }

        if (parsed.scheme == "https" && parsed.originKey() in approvedReleaseOrigins) return parsed
        if (isDebuggable && parsed.toString() in debugLoopbackOrigins) return parsed
        reject()
    }

    fun isSameOrigin(expected: HttpUrl, actual: HttpUrl): Boolean =
        expected.scheme == actual.scheme && expected.host == actual.host && expected.port == actual.port

    private fun parseOriginOnly(origin: String): HttpUrl {
        val parsed = origin.toHttpUrlOrNull() ?: reject()
        if (
            parsed.encodedUsername.isNotEmpty() ||
            parsed.encodedPassword.isNotEmpty() ||
            parsed.encodedPath != "/" ||
            parsed.query != null ||
            parsed.fragment != null
        ) {
            reject()
        }
        return parsed
    }

    private fun HttpUrl.originKey(): String = "$scheme://$host:$port"

    private fun reject(): Nothing = throw IllegalArgumentException("UNAPPROVED_ORIGIN")
}
