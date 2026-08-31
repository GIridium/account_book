package com.example.account_book.auth

import java.util.UUID

internal class AccessSession private constructor(
    val canonicalUserId: String,
    private val accessTokenValue: String,
    val generation: Long,
    val sessionId: String,
    val accessTokenExpiresInSeconds: Long,
    val refreshTokenExpiresInSeconds: Long,
) {
    fun authorizationSnapshot(): AuthorizationSnapshot = AuthorizationSnapshot(
        canonicalUserId = canonicalUserId,
        generation = generation,
        accessToken = accessTokenValue,
    )

    internal fun withGeneration(nextGeneration: Long): AccessSession = create(
        canonicalUserId = canonicalUserId,
        accessToken = accessTokenValue,
        generation = nextGeneration,
        sessionId = sessionId,
        accessTokenExpiresInSeconds = accessTokenExpiresInSeconds,
        refreshTokenExpiresInSeconds = refreshTokenExpiresInSeconds,
    )

    override fun toString(): String = "AccessSession(redacted)"

    companion object {
        const val MAX_TOKEN_BYTES = 8 * 1024

        fun create(
            canonicalUserId: String,
            accessToken: String,
            generation: Long,
            sessionId: String,
            accessTokenExpiresInSeconds: Long,
            refreshTokenExpiresInSeconds: Long,
        ): AccessSession {
            requireCanonicalUserId(canonicalUserId)
            requireValidRawToken(accessToken)
            require(generation >= 0) { "INVALID_ACCESS_GENERATION" }
            requireCanonicalUuid(sessionId, "INVALID_SESSION_ID")
            require(accessTokenExpiresInSeconds > 0) { "INVALID_ACCESS_EXPIRY" }
            require(refreshTokenExpiresInSeconds > 0) { "INVALID_REFRESH_EXPIRY" }
            return AccessSession(
                canonicalUserId,
                accessToken,
                generation,
                sessionId,
                accessTokenExpiresInSeconds,
                refreshTokenExpiresInSeconds,
            )
        }
    }
}

internal fun requireValidRawToken(token: String) {
    val bytes = token.toByteArray(Charsets.UTF_8)
    try {
        require(
            bytes.size in 1..AccessSession.MAX_TOKEN_BYTES &&
                !token.startsWith("Bearer ", ignoreCase = true) &&
                token.none { it.isWhitespace() || it.isISOControl() },
        ) { "INVALID_TOKEN" }
    } finally {
        bytes.fill(0)
    }
}

internal class AuthorizationSnapshot internal constructor(
    val canonicalUserId: String,
    val generation: Long,
    private val accessToken: String,
) {
    fun accessToken(): String = accessToken

    fun requestTag(replayCount: Int = 0): RequestAuthenticationTag = RequestAuthenticationTag(
        canonicalUserId = canonicalUserId,
        generation = generation,
        replayCount = replayCount,
    )

    override fun toString(): String = "AuthorizationSnapshot(redacted)"
}

internal class RequestAuthenticationTag internal constructor(
    val canonicalUserId: String,
    val generation: Long,
    val replayCount: Int,
) {
    init {
        requireCanonicalUserId(canonicalUserId)
        require(generation > 0) { "INVALID_ACCESS_GENERATION" }
        require(replayCount in 0..1) { "INVALID_REPLAY_COUNT" }
    }

    override fun toString(): String = "RequestAuthenticationTag(redacted)"
}

internal fun requireCanonicalUserId(userId: String) {
    require(userId.isNotEmpty() && userId.all { it in '0'..'9' }) { "INVALID_USER_ID" }
    val parsed = userId.toLongOrNull()
    require(parsed != null && parsed > 0L && parsed.toString() == userId) { "INVALID_USER_ID" }
}

internal fun requireCanonicalUuid(value: String, message: String) {
    val parsed = try {
        UUID.fromString(value)
    } catch (_: Throwable) {
        throw IllegalArgumentException(message)
    }
    if (parsed.toString() != value) throw IllegalArgumentException(message)
}
