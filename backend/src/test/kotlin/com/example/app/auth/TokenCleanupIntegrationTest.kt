package com.example.app.auth

import com.example.app.model.AccountStatus
import com.example.app.model.AuthSessionEntity
import com.example.app.model.RefreshTokenEntity
import com.example.app.model.RefreshTokenStatus
import com.example.app.model.SessionRevokeReason
import com.example.app.model.UserEntity
import com.example.app.repository.AuthSessionRepository
import com.example.app.repository.RefreshTokenRepository
import com.example.app.repository.UserRepository
import com.example.app.service.SessionTokenService
import com.example.app.service.AuthenticationStateCleanupBatch
import com.example.app.service.TokenCleanupJob
import com.example.app.support.PostgresIntegrationTest
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.ApplicationContext
import org.springframework.scheduling.annotation.Scheduled
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

@PostgresIntegrationTest
class TokenCleanupIntegrationTest {
    @Autowired lateinit var service: SessionTokenService
    @Autowired lateinit var users: UserRepository
    @Autowired lateinit var sessions: AuthSessionRepository
    @Autowired lateinit var tokens: RefreshTokenRepository
    @Autowired lateinit var applicationContext: ApplicationContext
    @Autowired lateinit var cleanupJob: TokenCleanupJob
    @Autowired lateinit var cleanupBatch: AuthenticationStateCleanupBatch

    @Test
    fun `scheduled cleanup defaults to hourly`() {
        val scheduled = TokenCleanupJob::class.java
            .getDeclaredMethod("cleanExpiredAuthenticationState")
            .getAnnotation(Scheduled::class.java)

        assertEquals("\${auth.cleanup.cron:0 0 * * * *}", scheduled.cron)
    }

    @Test
    fun `cleanup uses a dedicated transactional batch bean`() {
        assertTrue(applicationContext.containsBean("authenticationStateCleanupBatch"))
    }

    @Test
    fun `active used and revoked tokens remain before original expiry`() {
        val now = Instant.now()
        val active = token(session(now), RefreshTokenStatus.ACTIVE, now.plus(1, ChronoUnit.HOURS))
        val used = token(session(now), RefreshTokenStatus.USED, now.plus(1, ChronoUnit.HOURS))
        val revoked = token(session(now), RefreshTokenStatus.REVOKED, now.plus(1, ChronoUnit.HOURS))

        service.cleanupExpiredAuthenticationState()

        assertTrue(tokens.existsById(active.id))
        assertTrue(tokens.existsById(used.id))
        assertTrue(tokens.existsById(revoked.id))
    }

    @Test
    fun `cleanup deletes expired predecessor but never unexpired successor`() {
        val now = Instant.now()
        val session = session(now)
        val successor = token(session, RefreshTokenStatus.ACTIVE, now.plus(1, ChronoUnit.HOURS))
        val predecessor = token(
            session,
            RefreshTokenStatus.USED,
            now.minus(1, ChronoUnit.SECONDS),
            replacedBy = successor,
        )

        service.cleanupExpiredAuthenticationState()

        assertFalse(tokens.existsById(predecessor.id))
        assertTrue(tokens.existsById(successor.id))
    }

    @Test
    fun `revoked session remains while any retained refresh token exists`() {
        val now = Instant.now()
        val session = session(now, revoked = true)
        token(session, RefreshTokenStatus.REVOKED, now.plus(1, ChronoUnit.HOURS))

        service.cleanupExpiredAuthenticationState()

        assertTrue(sessions.existsById(session.id))
    }

    @Test
    fun `session deletes after every related token passes retention and is removed`() {
        val now = Instant.now()
        val session = session(now, revoked = true)
        val expired = token(session, RefreshTokenStatus.REVOKED, now.minus(1, ChronoUnit.SECONDS))

        service.cleanupExpiredAuthenticationState()

        assertFalse(tokens.existsById(expired.id))
        assertFalse(sessions.existsById(session.id))
    }

    @Test
    fun `scheduled cleanup drains more than one bounded batch`() {
        val now = Instant.now()
        val session = session(now, revoked = true)
        repeat(101) {
            token(session, RefreshTokenStatus.REVOKED, now.minusSeconds(1))
        }

        cleanupJob.cleanExpiredAuthenticationState()

        assertEquals(0, tokens.findAllBySession_IdOrderByCreatedAtAsc(session.id).size)
        assertFalse(sessions.existsById(session.id))
    }

    @Test
    fun `one batch gives tokens and sessions independent one hundred candidate quotas`() {
        val now = Instant.now()
        val tokenSession = session(now)
        repeat(100) {
            token(tokenSession, RefreshTokenStatus.REVOKED, now.minusSeconds(1))
        }
        val sessionIds = (1..100).map {
            session(now, revoked = true).id
        }

        val result = cleanupBatch.cleanBatch(100)

        assertEquals(100, result.tokenCandidates)
        assertEquals(100, result.sessionCandidates)
        assertEquals(100, result.deletedTokens)
        assertEquals(100, result.deletedSessions)
        assertTrue(sessionIds.none(sessions::existsById))
    }

    @Test
    fun `token empty cleanup continues across full session batches`() {
        val now = Instant.now()
        val sessionIds = (1..101).map {
            session(now, revoked = true).id
        }

        cleanupJob.cleanExpiredAuthenticationState()

        assertTrue(sessionIds.none(sessions::existsById))
    }

    @Test
    fun `cleanup job stops at twenty batches and at time budget`() {
        val batch = mock(AuthenticationStateCleanupBatch::class.java)
        `when`(batch.cleanBatch(100)).thenReturn(
            AuthenticationStateCleanupBatch.CleanupResult(
                deletedTokens = 100,
                deletedSessions = 100,
                deletedPendingUsers = 0,
                tokenCandidates = 100,
                sessionCandidates = 100,
                pendingUserCandidates = 0,
            )
        )
        TokenCleanupJob(batch).cleanExpiredAuthenticationState { 0L }
        verify(batch, times(20)).cleanBatch(100)

        val timedBatch = mock(AuthenticationStateCleanupBatch::class.java)
        val times = ArrayDeque(listOf(0L, 5_000_000_000L))
        TokenCleanupJob(timedBatch).cleanExpiredAuthenticationState {
            times.removeFirst()
        }
        verify(timedBatch, never()).cleanBatch(100)
    }

    @Test
    fun `cleanup job stops after a batch failure`() {
        val batch = mock(AuthenticationStateCleanupBatch::class.java)
        `when`(batch.cleanBatch(100)).thenThrow(IllegalStateException("test failure"))

        TokenCleanupJob(batch).cleanExpiredAuthenticationState { 0L }

        verify(batch, times(1)).cleanBatch(100)
    }

    private fun session(now: Instant, revoked: Boolean = false): AuthSessionEntity {
        val suffix = UUID.randomUUID().toString().replace("-", "")
        val user = users.save(
            UserEntity(
                username = "cleanup-$suffix",
                usernameNormalized = "cleanup-$suffix",
                email = "cleanup-$suffix@example.com",
                emailNormalized = "cleanup-$suffix@example.com",
                passwordHash = "test-hash",
                accountStatus = AccountStatus.ACTIVE,
                emailVerifiedAt = now,
                passwordChangedAt = now.minus(2, ChronoUnit.DAYS),
                createdAt = now.minus(2, ChronoUnit.DAYS),
                updatedAt = now,
            )
        )
        return sessions.saveAndFlush(
            AuthSessionEntity(
                user = user,
                deviceIdHash = ByteArray(32) { 7 },
                deviceName = "cleanup",
                createdAt = now.minus(1, ChronoUnit.DAYS),
                lastUsedAt = now.minus(1, ChronoUnit.DAYS),
                expiresAt = now.plus(1, ChronoUnit.DAYS),
                revokedAt = if (revoked) now.minusSeconds(10) else null,
                revokeReason = if (revoked) SessionRevokeReason.LOGOUT else null,
            )
        )
    }

    private fun token(
        session: AuthSessionEntity,
        status: RefreshTokenStatus,
        expiresAt: Instant,
        replacedBy: RefreshTokenEntity? = null,
    ): RefreshTokenEntity {
        val createdAt = expiresAt.minus(30, ChronoUnit.DAYS)
        return tokens.saveAndFlush(
            RefreshTokenEntity(
                session = session,
                secretHash = ByteArray(32) { 8 },
                status = status,
                createdAt = createdAt,
                expiresAt = expiresAt,
                usedAt = if (status == RefreshTokenStatus.USED) createdAt.plusSeconds(1) else null,
                revokedAt = if (status == RefreshTokenStatus.REVOKED) createdAt.plusSeconds(1) else null,
                replacedBy = replacedBy,
            )
        )
    }
}
