package com.example.app.service

import com.example.app.dto.AuthTokenResponse
import com.example.app.dto.UserResponse
import com.example.app.model.AuthSessionEntity
import com.example.app.model.RefreshTokenEntity
import com.example.app.model.RefreshTokenStatus
import com.example.app.model.UserEntity
import com.example.app.repository.AuthSessionRepository
import com.example.app.repository.RefreshTokenRepository
import com.example.app.security.JwtTokenService
import org.springframework.stereotype.Service
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Clock
import java.time.Duration
import java.util.Base64
import java.util.UUID

@Service
class SessionTokenService(
    private val sessions: AuthSessionRepository,
    private val refreshTokens: RefreshTokenRepository,
    private val jwtTokens: JwtTokenService,
    private val clock: Clock,
) {
    private val random = SecureRandom()

    fun createSession(user: UserEntity, deviceId: String, deviceName: String): SessionCredentials {
        require(deviceId.isNotBlank()) { "deviceId is required" }
        val safeDeviceName = sanitizeDeviceName(deviceName)
        val now = clock.instant()
        val expiry = now.plus(SESSION_TTL)
        val session = sessions.save(
            AuthSessionEntity(
                user = user,
                deviceIdHash = sha256(deviceId.toByteArray(Charsets.UTF_8)),
                deviceName = safeDeviceName,
                createdAt = now,
                lastUsedAt = now,
                expiresAt = expiry,
            )
        )
        val tokenId = UUID.randomUUID()
        val secretBytes = ByteArray(32).also(random::nextBytes)
        val secret = Base64.getUrlEncoder().withoutPadding().encodeToString(secretBytes)
        refreshTokens.save(
            RefreshTokenEntity(
                id = tokenId,
                session = session,
                secretHash = sha256(secret.toByteArray(Charsets.US_ASCII)),
                status = RefreshTokenStatus.ACTIVE,
                createdAt = now,
                expiresAt = expiry,
            )
        )
        return SessionCredentials(
            session = session,
            refreshToken = "rt_$tokenId.$secret",
        )
    }

    fun response(user: UserEntity, credentials: SessionCredentials): AuthTokenResponse {
        val access = jwtTokens.issueAccessToken(requireNotNull(user.id), credentials.session.id)
        return AuthTokenResponse(
            accessToken = access.value,
            accessTokenExpiresInSeconds = access.expiresInSeconds,
            refreshToken = credentials.refreshToken,
            refreshTokenExpiresInSeconds = SESSION_TTL.seconds,
            sessionId = credentials.session.id,
            user = UserResponse.from(user),
        )
    }

    private fun sanitizeDeviceName(value: String): String {
        val sanitized = value.filterNot(Character::isISOControl).trim()
        require(sanitized.isNotEmpty()) { "deviceName is required" }
        require(sanitized.length <= 100) { "deviceName is too long" }
        return sanitized
    }

    private fun sha256(value: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(value)

    data class SessionCredentials(
        val session: AuthSessionEntity,
        val refreshToken: String,
    )

    companion object {
        val SESSION_TTL: Duration = Duration.ofDays(30)
    }
}
