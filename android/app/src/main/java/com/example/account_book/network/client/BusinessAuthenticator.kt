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
import com.example.account_book.network.ApprovedOriginPolicy
import com.example.account_book.network.api.RefreshApi
import com.example.account_book.network.model.v5.AuthTokenResponseDto
import com.example.account_book.network.model.v5.RefreshRequestDto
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

internal class BusinessAuthenticator(
    private val approvedOrigin: HttpUrl,
    private val tokenCoordinator: TokenCoordinator,
    private val credentialStore: RefreshCredentialStore,
    private val refreshApi: RefreshApi,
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
            requireReauthentication(failedTag)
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
            -> null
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

    private suspend fun refresh(failedTag: RequestAuthenticationTag): RefreshRecoveryResult {
        val credential = try {
            credentialStore.read(failedTag.canonicalUserId)
        } catch (_: Exception) {
            return requireReauthentication(failedTag)
        } ?: return requireReauthentication(failedTag)
        return credential.use { ownedCredential ->
            val oldRefreshBytes = try {
                ownedCredential.refreshTokenCopy()
            } catch (_: Exception) {
                return@use requireReauthentication(failedTag)
            }
            try {
                val oldRefresh = decodeUtf8(oldRefreshBytes)
                    ?: return@use requireReauthentication(failedTag, oldRefreshBytes)
                try {
                    validateRawSecret(oldRefresh)
                } catch (_: Exception) {
                    return@use requireReauthentication(failedTag, oldRefreshBytes)
                }
                val response = try {
                    refreshApi.refresh(RefreshRequestDto(oldRefresh))
                } catch (_: Exception) {
                    return@use requireReauthentication(failedTag, oldRefreshBytes)
                }
                if (response.code() == RATE_LIMITED) {
                    response.errorBody()?.close()
                    tokenCoordinator.clearIfCurrent(failedTag)
                    return@use RefreshTemporarilyUnavailable(parseRetryAfter(response.headers()[RETRY_AFTER]))
                }
                if (response.code() != OK) {
                    response.errorBody()?.close()
                    return@use requireReauthentication(failedTag, oldRefreshBytes)
                }
                val validated = validateSuccess(response.body(), failedTag.canonicalUserId, oldRefreshBytes)
                    ?: return@use requireReauthentication(failedTag, oldRefreshBytes)
                val newRefreshBytes = validated.refreshToken.toByteArray(Charsets.UTF_8)
                try {
                    val rotated = try {
                        credentialStore.compareAndRotate(
                            expectedUserId = failedTag.canonicalUserId,
                            expectedRefreshToken = oldRefreshBytes,
                            newRefreshToken = newRefreshBytes,
                        )
                    } catch (_: Exception) {
                        return@use requireReauthentication(
                            failedTag = failedTag,
                            expectedRefreshToken = newRefreshBytes,
                            alternateExpectedRefreshToken = oldRefreshBytes,
                        )
                    }
                    if (!rotated) return@use requireReauthentication(failedTag, oldRefreshBytes)
                    val snapshot = tokenCoordinator.publishRefresh(failedTag, validated.accessSession)
                        ?: return@use requireReauthentication(failedTag, newRefreshBytes)
                    RefreshRecovered(snapshot)
                } finally {
                    newRefreshBytes.fill(0)
                }
            } finally {
                oldRefreshBytes.fill(0)
            }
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
            if (!isCanonicalUuid(userId) || userId != expectedUserId) return null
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
        failedTag: RequestAuthenticationTag,
        expectedRefreshToken: ByteArray? = null,
        alternateExpectedRefreshToken: ByteArray? = null,
    ): ReauthenticationRequired {
        tokenCoordinator.clearIfCurrent(failedTag)
        if (expectedRefreshToken != null) {
            val invalidated = try {
                credentialStore.invalidateIfMatches(failedTag.canonicalUserId, expectedRefreshToken)
            } catch (_: Exception) {
                false
            }
            if (!invalidated && alternateExpectedRefreshToken != null) {
                try {
                    credentialStore.invalidateIfMatches(
                        failedTag.canonicalUserId,
                        alternateExpectedRefreshToken,
                    )
                } catch (_: Exception) {
                }
            }
        }
        return ReauthenticationRequired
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

    private fun parseRetryAfter(value: String?): Long? {
        if (value == null || !RETRY_AFTER_PATTERN.matches(value)) return null
        return value.toLongOrNull()
    }

    override fun toString(): String = "BusinessAuthenticator(redacted)"

    private class ValidatedRefresh(
        val refreshToken: String,
        val accessSession: AccessSession,
    )

    private companion object {
        const val AUTHORIZATION = "Authorization"
        const val OK = 200
        const val RATE_LIMITED = 429
        const val RETRY_AFTER = "Retry-After"
        val RETRY_AFTER_PATTERN = Regex("0|[1-9][0-9]*")
    }
}
