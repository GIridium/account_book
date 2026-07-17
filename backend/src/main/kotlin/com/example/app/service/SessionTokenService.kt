package com.example.app.service

import com.example.app.dto.AuthTokenResponse
import com.example.app.exception.AuthException
import com.example.app.dto.UserResponse
import com.example.app.model.AuthSessionEntity
import com.example.app.model.RefreshTokenEntity
import com.example.app.model.RefreshTokenStatus
import com.example.app.model.UserEntity
import com.example.app.model.AccountStatus
import com.example.app.model.SessionRevokeReason
import com.example.app.repository.AuthSessionRepository
import com.example.app.repository.RefreshTokenRepository
import com.example.app.security.JwtTokenService
import org.springframework.stereotype.Service
import org.springframework.http.HttpStatus
import org.springframework.transaction.support.TransactionTemplate
import org.springframework.data.domain.PageRequest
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
    private val rateLimiter: AuthRateLimiter,
    private val transactionTemplate: TransactionTemplate,
) {
    private val random = SecureRandom()

    fun createSession(user: UserEntity, deviceId: String, deviceName: String): SessionCredentials {
        require(deviceId.isNotBlank()) { "deviceId is required" }
        return createSessionFromStoredDevice(
            user,
            sha256(deviceId.toByteArray(Charsets.UTF_8)),
            sanitizeDeviceName(deviceName),
        )
    }

    fun createSessionFromStoredDevice(
        user: UserEntity,
        deviceIdHash: ByteArray,
        deviceName: String,
    ): SessionCredentials {
        require(deviceIdHash.size == 32) { "device hash is invalid" }
        val safeDeviceName = sanitizeDeviceName(deviceName)
        val now = clock.instant()
        val expiry = now.plus(SESSION_TTL)
        val session = sessions.save(
            AuthSessionEntity(
                user = user,
                deviceIdHash = deviceIdHash.copyOf(),
                deviceName = safeDeviceName,
                createdAt = now,
                lastUsedAt = now,
                expiresAt = expiry,
            )
        )
        val refresh = createRefreshToken(session, now, expiry)
        return SessionCredentials(
            session = session,
            refreshToken = refresh.raw,
        )
    }

    fun revokeCurrentSession(userId: Long, sessionId: UUID, reason: SessionRevokeReason) {
        transactionTemplate.executeWithoutResult {
            val session = sessions.findByIdForUpdate(sessionId)
            if (session != null && session.user.id == userId) {
                revokeSession(session, reason, clock.instant())
            }
        }
    }

    fun revokeAllSessions(userId: Long, reason: SessionRevokeReason) {
        transactionTemplate.executeWithoutResult {
            revokeAllSessionsInCurrentTransaction(userId, reason, clock.instant())
        }
    }

    fun revokeAllSessionsInCurrentTransaction(
        userId: Long,
        reason: SessionRevokeReason,
        now: java.time.Instant,
    ) {
        sessions.findAllByUserIdForUpdate(userId).forEach { revokeSession(it, reason, now) }
    }

    fun currentDeviceForUpdate(userId: Long, sessionId: UUID): StoredDevice {
        val session = sessions.findByIdForUpdate(sessionId)
            ?.takeIf { it.user.id == userId }
            ?: throw AuthException(HttpStatus.NOT_FOUND, "RESOURCE_NOT_FOUND", "Resource not found")
        return StoredDevice(session.deviceIdHash.copyOf(), session.deviceName)
    }

    fun refresh(rawToken: String, clientIp: String): AuthTokenResponse {
        val parsed = parse(rawToken) ?: throw reauthenticationRequired()
        val sessionId = refreshTokens.findSessionIdByTokenId(parsed.id)
        rateLimiter.check(AuthAction.REFRESH, (sessionId ?: parsed.id).toString(), clientIp)

        val result = transactionTemplate.execute {
            val token = refreshTokens.findByIdForUpdate(parsed.id)
                ?: return@execute RefreshResult.Invalid
            if (!MessageDigest.isEqual(token.secretHash, sha256(parsed.secret.toByteArray(Charsets.US_ASCII)))) {
                return@execute RefreshResult.Invalid
            }
            val session = token.session
            val user = session.user
            val now = clock.instant()
            if (
                session.revokedAt != null ||
                !session.expiresAt.isAfter(now) ||
                user.accountStatus != AccountStatus.ACTIVE ||
                !token.expiresAt.isAfter(now)
            ) {
                return@execute RefreshResult.Invalid
            }
            if (token.status == RefreshTokenStatus.USED) {
                session.revokedAt = now
                session.revokeReason = SessionRevokeReason.REFRESH_TOKEN_REUSE
                refreshTokens.findFirstBySession_IdAndStatus(
                    session.id,
                    RefreshTokenStatus.ACTIVE,
                )?.let { active ->
                    active.status = RefreshTokenStatus.REVOKED
                    active.revokedAt = now
                    refreshTokens.save(active)
                }
                sessions.save(session)
                refreshTokens.flush()
                return@execute RefreshResult.Reused
            }
            if (token.status != RefreshTokenStatus.ACTIVE) {
                return@execute RefreshResult.Invalid
            }

            token.status = RefreshTokenStatus.USED
            token.usedAt = now
            refreshTokens.saveAndFlush(token)
            val expiry = now.plus(SESSION_TTL)
            val replacement = createRefreshToken(session, now, expiry)
            token.replacedBy = replacement.entity
            session.lastUsedAt = now
            session.expiresAt = expiry
            refreshTokens.save(token)
            sessions.save(session)
            RefreshResult.Success(user, SessionCredentials(session, replacement.raw))
        } ?: RefreshResult.Invalid

        if (result !is RefreshResult.Success) throw reauthenticationRequired()
        return response(result.user, result.credentials)
    }

    fun cleanupExpiredAuthenticationState(batchSize: Int = 100): CleanupResult {
        require(batchSize in 1..1000) { "cleanup batch size is invalid" }
        return requireNotNull(transactionTemplate.execute {
            val now = clock.instant()
            var deletedTokens = 0
            refreshTokens.findExpiredForCleanup(now, PageRequest.of(0, batchSize))
                .forEach { token ->
                    if (!refreshTokens.existsByReplacedBy_Id(token.id)) {
                        refreshTokens.delete(token)
                        refreshTokens.flush()
                        deletedTokens += 1
                    }
                }

            var deletedSessions = 0
            sessions.findCleanupCandidates(now, PageRequest.of(0, batchSize))
                .forEach { session ->
                    if (!refreshTokens.existsBySession_Id(session.id)) {
                        sessions.delete(session)
                        sessions.flush()
                        deletedSessions += 1
                    }
                }
            CleanupResult(deletedTokens, deletedSessions)
        })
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

    private fun createRefreshToken(
        session: AuthSessionEntity,
        now: java.time.Instant,
        expiry: java.time.Instant,
    ): CreatedRefreshToken {
        val tokenId = UUID.randomUUID()
        val secretBytes = ByteArray(32).also(random::nextBytes)
        val secret = Base64.getUrlEncoder().withoutPadding().encodeToString(secretBytes)
        val entity = refreshTokens.save(
            RefreshTokenEntity(
                id = tokenId,
                session = session,
                secretHash = sha256(secret.toByteArray(Charsets.US_ASCII)),
                status = RefreshTokenStatus.ACTIVE,
                createdAt = now,
                expiresAt = expiry,
            )
        )
        return CreatedRefreshToken(entity, "rt_$tokenId.$secret")
    }

    private fun parse(raw: String): ParsedRefreshToken? {
        if (!raw.startsWith("rt_")) return null
        val parts = raw.substring(3).split('.', limit = 2)
        if (parts.size != 2) return null
        val id = runCatching { UUID.fromString(parts[0]) }.getOrNull() ?: return null
        val secret = parts[1]
        val decoded = runCatching { Base64.getUrlDecoder().decode(secret) }.getOrNull() ?: return null
        if (decoded.size < 32) return null
        return ParsedRefreshToken(id, secret)
    }

    private fun reauthenticationRequired() = AuthException(
        HttpStatus.UNAUTHORIZED,
        "AUTH_REAUTHENTICATION_REQUIRED",
        "Authentication renewal failed; sign in again",
    )

    private fun revokeSession(
        session: AuthSessionEntity,
        reason: SessionRevokeReason,
        now: java.time.Instant,
    ) {
        if (session.revokedAt == null) {
            session.revokedAt = now
            session.revokeReason = reason
            refreshTokens.findFirstBySession_IdAndStatus(
                session.id,
                RefreshTokenStatus.ACTIVE,
            )?.let { token ->
                token.status = RefreshTokenStatus.REVOKED
                token.revokedAt = now
                refreshTokens.save(token)
            }
            sessions.save(session)
        }
    }

    data class SessionCredentials(
        val session: AuthSessionEntity,
        val refreshToken: String,
    )

    private data class CreatedRefreshToken(val entity: RefreshTokenEntity, val raw: String)
    private data class ParsedRefreshToken(val id: UUID, val secret: String)
    private sealed interface RefreshResult {
        data object Invalid : RefreshResult
        data object Reused : RefreshResult
        data class Success(
            val user: UserEntity,
            val credentials: SessionCredentials,
        ) : RefreshResult
    }

    data class CleanupResult(val deletedTokens: Int, val deletedSessions: Int)
    data class StoredDevice(val deviceIdHash: ByteArray, val deviceName: String)

    companion object {
        val SESSION_TTL: Duration = Duration.ofDays(30)
    }
}
