package com.example.account_book.network.client

import com.example.account_book.auth.AccessSession
import com.example.account_book.auth.AuthorizationSnapshot
import com.example.account_book.auth.ReauthenticationRequired
import com.example.account_book.auth.RefreshFlightKey
import com.example.account_book.auth.RefreshRecovered
import com.example.account_book.auth.RefreshRecoveryResult
import com.example.account_book.auth.RefreshSingleFlight
import com.example.account_book.auth.RefreshTemporarilyUnavailable
import com.example.account_book.auth.RequestAuthenticationTag
import com.example.account_book.auth.TokenCoordinator
import com.example.account_book.auth.requireCanonicalUserId
import com.example.account_book.network.ApprovedOriginPolicy
import com.example.account_book.network.api.RefreshApi
import com.example.account_book.network.model.v5.AuthTokenResponseDto
import com.example.account_book.network.model.v5.RefreshRequestDto
import com.example.account_book.security.RefreshCredential
import com.example.account_book.security.RefreshCredentialStore
import kotlinx.coroutines.runBlocking
import okhttp3.Authenticator
import okhttp3.HttpUrl
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest

internal fun interface SessionRefreshRecovery {
    suspend fun recover(
        credential: RefreshCredential,
        preserveCredentialOnTransportFailure: Boolean,
        publish: suspend (AccessSession) -> AuthorizationSnapshot?,
    ): RefreshRecoveryResult
}

internal class SharedSessionRefreshRecovery(
    private val credentialStore: RefreshCredentialStore,
    private val refreshApi: RefreshApi,
) : SessionRefreshRecovery {
    override suspend fun recover(
        credential: RefreshCredential,
        preserveCredentialOnTransportFailure: Boolean,
        publish: suspend (AccessSession) -> AuthorizationSnapshot?,
    ): RefreshRecoveryResult {
        val expectedUserId = credential.userId
        val oldRefreshBytes = try {
            credential.refreshTokenCopy()
        } catch (_: Exception) {
            return ReauthenticationRequired
        }
        try {
            val oldRefresh = decodeUtf8(oldRefreshBytes)
                ?: return requireReauthentication(expectedUserId, oldRefreshBytes)
            try {
                validateRawSecret(oldRefresh)
            } catch (_: Exception) {
                return requireReauthentication(expectedUserId, oldRefreshBytes)
            }
            val response = try {
                refreshApi.refresh(RefreshRequestDto(oldRefresh))
            } catch (_: Exception) {
                if (preserveCredentialOnTransportFailure) {
                    return RefreshTemporarilyUnavailable(null)
                }
                return requireReauthentication(expectedUserId, oldRefreshBytes)
            }
            if (response.code() == RATE_LIMITED) {
                response.errorBody()?.close()
                return RefreshTemporarilyUnavailable(parseRetryAfter(response.headers()[RETRY_AFTER]))
            }
            if (response.code() != OK) {
                response.errorBody()?.close()
                return requireReauthentication(expectedUserId, oldRefreshBytes)
            }
            val validated = validateSuccess(response.body(), expectedUserId, oldRefreshBytes)
                ?: return requireReauthentication(expectedUserId, oldRefreshBytes)
            val newRefreshBytes = validated.refreshToken.toByteArray(Charsets.UTF_8)
            try {
                val rotated = try {
                    credentialStore.compareAndRotate(
                        expectedUserId = expectedUserId,
                        expectedRefreshToken = oldRefreshBytes,
                        newRefreshToken = newRefreshBytes,
                    )
                } catch (_: Exception) {
                    return requireReauthentication(
                        expectedUserId = expectedUserId,
                        expectedRefreshToken = newRefreshBytes,
                        alternateExpectedRefreshToken = oldRefreshBytes,
                    )
                }
                if (!rotated) return requireReauthentication(expectedUserId, oldRefreshBytes)
                val snapshot = publish(validated.accessSession)
                    ?: return requireReauthentication(expectedUserId, newRefreshBytes)
                return RefreshRecovered(snapshot)
            } finally {
                newRefreshBytes.fill(0)
            }
        } finally {
            oldRefreshBytes.fill(0)
        }
    }

    private fun validateSuccess(
        body: AuthTokenResponseDto?,
        expectedUserId: String,
        oldRefreshBytes: ByteArray,
    ): ValidatedRefresh? {
        return try {
            val value = body ?: return null
            if (value.tokenType != "Bearer") return null
            val userId = value.user.id
            if (!isCanonicalUserId(userId) || userId != expectedUserId) return null
            if (value.user.accountStatus != "ACTIVE") return null
            validateRawSecret(value.accessToken)
            validateRawSecret(value.refreshToken)
            val newRefreshBytes = value.refreshToken.toByteArray(Charsets.UTF_8)
            val sameRefresh = try {
                MessageDigest.isEqual(oldRefreshBytes, newRefreshBytes)
            } finally {
                newRefreshBytes.fill(0)
            }
            if (sameRefresh) return null
            if (value.accessTokenExpiresInSeconds <= 0 || value.refreshTokenExpiresInSeconds <= 0) return null
            val sessionId = value.sessionId.toString()
            if (!isCanonicalUuid(sessionId)) return null
            ValidatedRefresh(
                refreshToken = value.refreshToken,
                accessSession = AccessSession.create(
                    canonicalUserId = userId,
                    accessToken = value.accessToken,
                    generation = 0,
                    sessionId = sessionId,
                    accessTokenExpiresInSeconds = value.accessTokenExpiresInSeconds,
                    refreshTokenExpiresInSeconds = value.refreshTokenExpiresInSeconds,
                ),
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun requireReauthentication(
        expectedUserId: String,
        expectedRefreshToken: ByteArray,
        alternateExpectedRefreshToken: ByteArray? = null,
    ): ReauthenticationRequired {
        val invalidated = try {
            credentialStore.invalidateIfMatches(expectedUserId, expectedRefreshToken)
        } catch (_: Exception) {
            false
        }
        if (!invalidated && alternateExpectedRefreshToken != null) {
            try {
                credentialStore.invalidateIfMatches(expectedUserId, alternateExpectedRefreshToken)
            } catch (_: Exception) {
                // Failure remains fail-closed and no credential detail is emitted.
            }
        }
        return ReauthenticationRequired
    }

    override fun toString(): String = "SharedSessionRefreshRecovery(redacted)"

    private class ValidatedRefresh(
        val refreshToken: String,
        val accessSession: AccessSession,
    )

    private companion object {
        const val OK = 200
        const val RATE_LIMITED = 429
        const val RETRY_AFTER = "Retry-After"
    }
}

internal class BusinessAuthenticator(
    private val approvedOrigin: HttpUrl,
    private val tokenCoordinator: TokenCoordinator,
    private val credentialStore: RefreshCredentialStore,
    private val refreshRecovery: SessionRefreshRecovery,
    private val singleFlight: RefreshSingleFlight,
) : Authenticator {
    override fun authenticate(route: Route?, response: Response): Request? {
        val failedTag = response.request.tag(RequestAuthenticationTag::class.java) ?: return null
        if (failedTag.replayCount >= 1) return null
        if (!ApprovedOriginPolicy.isSameOrigin(approvedOrigin, response.request.url)) return null

        val current = tokenCoordinator.authorizationSnapshot() ?: return null
        if (current.canonicalUserId != failedTag.canonicalUserId) return null
        if (current.generation > failedTag.generation) return followUp(response.request, current)
        if (current.generation != failedTag.generation) return null

        val result = try {
            runBlocking {
                singleFlight.execute(RefreshFlightKey(failedTag.canonicalUserId, failedTag.generation)) {
                    refresh(failedTag)
                }
            }
        } catch (_: Exception) {
            tokenCoordinator.clearIfCurrent(failedTag)
            ReauthenticationRequired
        }
        return when (result) {
            is RefreshRecovered -> {
                val latest = tokenCoordinator.authorizationSnapshot()
                if (
                    latest == null ||
                    latest.canonicalUserId != result.snapshot.canonicalUserId ||
                    latest.generation < result.snapshot.generation
                ) {
                    null
                } else {
                    followUp(response.request, latest)
                }
            }
            ReauthenticationRequired,
            is RefreshTemporarilyUnavailable,
            -> {
                tokenCoordinator.clearIfCurrent(failedTag)
                null
            }
        }
    }

    private suspend fun refresh(failedTag: RequestAuthenticationTag): RefreshRecoveryResult {
        val credential = try {
            credentialStore.read(failedTag.canonicalUserId)
        } catch (_: Exception) {
            null
        } ?: return ReauthenticationRequired
        return credential.use { ownedCredential ->
            refreshRecovery.recover(
                credential = ownedCredential,
                preserveCredentialOnTransportFailure = false,
            ) { refreshedSession ->
                tokenCoordinator.publishRefresh(failedTag, refreshedSession)
            }
        }
    }

    private fun followUp(failedRequest: Request, snapshot: AuthorizationSnapshot): Request? {
        if (!ApprovedOriginPolicy.isSameOrigin(approvedOrigin, failedRequest.url)) return null
        val priorTag = failedRequest.tag(RequestAuthenticationTag::class.java) ?: return null
        if (priorTag.replayCount >= 1 || priorTag.canonicalUserId != snapshot.canonicalUserId) return null
        val token = try {
            snapshot.accessToken().also(::validateRawSecret)
        } catch (_: Exception) {
            return null
        }
        return failedRequest.newBuilder()
            .header(AUTHORIZATION, "Bearer $token")
            .tag(RequestAuthenticationTag::class.java, snapshot.requestTag(replayCount = 1))
            .build()
    }

    override fun toString(): String = "BusinessAuthenticator(redacted)"

    private companion object {
        const val AUTHORIZATION = "Authorization"
    }
}

private fun decodeUtf8(bytes: ByteArray): String? = try {
    Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(bytes))
        .toString()
} catch (_: Exception) {
    null
}

private fun validateRawSecret(secret: String) {
    val bytes = secret.toByteArray(Charsets.UTF_8)
    try {
        require(
            secret.isNotEmpty() &&
                bytes.size <= AccessSession.MAX_TOKEN_BYTES &&
                !secret.startsWith("Bearer ", ignoreCase = true) &&
                secret.none { it.isWhitespace() || it.isISOControl() },
        ) { "INVALID_TOKEN" }
    } finally {
        bytes.fill(0)
    }
}

private fun isCanonicalUuid(value: String): Boolean = try {
    java.util.UUID.fromString(value).toString() == value
} catch (_: Exception) {
    false
}

private fun isCanonicalUserId(value: String): Boolean = runCatching {
    requireCanonicalUserId(value)
}.isSuccess

private fun parseRetryAfter(value: String?): Long? {
    if (value == null || !RETRY_AFTER_PATTERN.matches(value)) return null
    return value.toLongOrNull()
}

private val RETRY_AFTER_PATTERN = Regex("0|[1-9][0-9]*")
