package com.example.app.auth

import com.example.app.model.AccountStatus
import com.example.app.model.AuthChallengeEntity
import com.example.app.model.AuthChallengeType
import com.example.app.model.AuthSessionEntity
import com.example.app.model.RefreshTokenEntity
import com.example.app.model.RefreshTokenStatus
import com.example.app.model.SessionRevokeReason
import com.example.app.model.UserEntity
import com.example.app.repository.AuthChallengeRepository
import com.example.app.repository.AuthSessionRepository
import com.example.app.repository.RefreshTokenRepository
import com.example.app.repository.UserRepository
import com.example.app.support.PostgresIntegrationTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.data.domain.PageRequest
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

@PostgresIntegrationTest
@Transactional
class AuthPersistenceIntegrationTest {

    @Autowired
    private lateinit var userRepository: UserRepository

    @Autowired
    private lateinit var sessionRepository: AuthSessionRepository

    @Autowired
    private lateinit var refreshTokenRepository: RefreshTokenRepository

    @Autowired
    private lateinit var challengeRepository: AuthChallengeRepository

    @Test
    fun `find refresh token for update obtains one mutable row`() {
        val session = sessionRepository.save(newSession(newUser()))
        val token = refreshTokenRepository.save(newRefreshToken(session))
        refreshTokenRepository.flush()

        val locked = refreshTokenRepository.findByIdForUpdate(token.id)

        assertNotNull(locked)
        locked!!.status = RefreshTokenStatus.USED
        locked.usedAt = Instant.now()
        refreshTokenRepository.flush()
        assertEquals(RefreshTokenStatus.USED, refreshTokenRepository.findById(token.id).get().status)
    }

    @Test
    fun `challenge attempt increment and consume are transactional`() {
        val user = newUser()
        val challenge = challengeRepository.save(
            AuthChallengeEntity(
                user = user,
                type = AuthChallengeType.EMAIL_VERIFICATION,
                codeMac = ByteArray(32) { 4 },
                createdAt = Instant.now(),
                expiresAt = Instant.now().plus(10, ChronoUnit.MINUTES),
                lastSentAt = Instant.now(),
            )
        )
        challengeRepository.flush()

        val locked = challengeRepository.findCurrentForUpdate(
            userId = user.id!!,
            type = AuthChallengeType.EMAIL_VERIFICATION,
            pageable = PageRequest.of(0, 1),
        ).firstOrNull()

        assertNotNull(locked)
        locked!!.attemptCount += 1
        locked.consumedAt = Instant.now()
        challengeRepository.flush()

        val saved = challengeRepository.findById(challenge.id).get()
        assertEquals(1, saved.attemptCount)
        assertNotNull(saved.consumedAt)
    }

    @Test
    fun `session revoke keeps token rows until original expiry`() {
        val session = sessionRepository.save(newSession(newUser()))
        val token = refreshTokenRepository.save(newRefreshToken(session))
        refreshTokenRepository.flush()
        val originalExpiry = token.expiresAt

        session.revokedAt = Instant.now()
        session.revokeReason = SessionRevokeReason.LOGOUT
        token.status = RefreshTokenStatus.REVOKED
        token.revokedAt = Instant.now()
        sessionRepository.flush()
        refreshTokenRepository.flush()

        assertTrue(refreshTokenRepository.existsById(token.id))
        assertEquals(originalExpiry, refreshTokenRepository.findById(token.id).get().expiresAt)
    }

    @Test
    fun `user lookup uses normalized username or email`() {
        val suffix = UUID.randomUUID().toString().replace("-", "")
        val user = userRepository.save(
            UserEntity(
                username = "Alice-$suffix",
                usernameNormalized = "alice-$suffix",
                email = "Alice-$suffix@example.com",
                emailNormalized = "alice-$suffix@example.com",
                passwordHash = "argon2id-test-hash",
                nickname = "Alice",
                accountStatus = AccountStatus.PENDING_VERIFICATION,
            )
        )
        userRepository.flush()

        assertEquals(user.id, userRepository.findByUsernameNormalized("alice-$suffix")?.id)
        assertEquals(user.id, userRepository.findByEmailNormalized("alice-$suffix@example.com")?.id)
    }

    private fun newUser(): UserEntity {
        val suffix = UUID.randomUUID().toString().replace("-", "")
        return userRepository.save(
            UserEntity(
                username = "user-$suffix",
                usernameNormalized = "user-$suffix",
                email = "user-$suffix@example.com",
                emailNormalized = "user-$suffix@example.com",
                passwordHash = "argon2id-test-hash",
                nickname = "Test User",
                accountStatus = AccountStatus.PENDING_VERIFICATION,
            )
        )
    }

    private fun newSession(user: UserEntity): AuthSessionEntity {
        val now = Instant.now()
        return AuthSessionEntity(
            user = user,
            deviceIdHash = ByteArray(32) { 5 },
            deviceName = "test device",
            createdAt = now,
            lastUsedAt = now,
            expiresAt = now.plus(30, ChronoUnit.DAYS),
        )
    }

    private fun newRefreshToken(session: AuthSessionEntity): RefreshTokenEntity {
        val now = Instant.now()
        return RefreshTokenEntity(
            session = session,
            secretHash = ByteArray(32) { 6 },
            status = RefreshTokenStatus.ACTIVE,
            createdAt = now,
            expiresAt = now.plus(30, ChronoUnit.DAYS),
        )
    }
}
