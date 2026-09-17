package com.example.app.auth

import com.example.app.config.AuthProperties
import com.example.app.dto.RegisterRequest
import com.example.app.dto.ResendVerificationRequest
import com.example.app.exception.AuthException
import com.example.app.exception.RateLimitException
import com.example.app.model.AccountStatus
import com.example.app.model.UserEntity
import com.example.app.repository.AuthChallengeRepository
import com.example.app.repository.AuthRateLimitBucketRepository
import com.example.app.repository.UserRepository
import com.example.app.security.CurrentUserProvider
import com.example.app.security.PasswordHasher
import com.example.app.service.AuthChallengeService
import com.example.app.service.AuthMailTaskDispatcher
import com.example.app.service.AuthAction
import com.example.app.service.AuthRateLimitBucketTransaction
import com.example.app.service.AuthRateLimitKeyHasher
import com.example.app.service.AuthService
import com.example.app.service.EmailDeliveryFailureReporter
import com.example.app.service.IdentifierNormalizer
import com.example.app.service.PostgresAuthRateLimiter
import com.example.app.service.SessionTokenService
import com.example.app.support.FakeEmailSender
import com.example.app.support.PostgresIntegrationTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Instant
import java.util.UUID

@PostgresIntegrationTest
class Bug01RegistrationRateLimitIntegrationTest {
    @Autowired private lateinit var users: UserRepository
    @Autowired private lateinit var challenges: AuthChallengeRepository
    @Autowired private lateinit var normalizer: IdentifierNormalizer
    @Autowired private lateinit var passwordHasher: PasswordHasher
    @Autowired private lateinit var challengeService: AuthChallengeService
    @Autowired private lateinit var fakeEmailSender: FakeEmailSender
    @Autowired private lateinit var bucketRepository: AuthRateLimitBucketRepository
    @Autowired private lateinit var keyHasher: AuthRateLimitKeyHasher
    @Autowired private lateinit var properties: AuthProperties
    @Autowired private lateinit var transactionTemplate: TransactionTemplate
    @Autowired private lateinit var clock: Clock
    @Autowired private lateinit var sessionTokenService: SessionTokenService
    @Autowired private lateinit var currentUserProvider: CurrentUserProvider
    @Autowired private lateinit var deliveryFailureReporter: EmailDeliveryFailureReporter
    @Autowired private lateinit var mailTaskDispatcher: AuthMailTaskDispatcher

    @Test
    fun `username conflict does not consume verification send interval before a mail is accepted`() {
        fakeEmailSender.reset()
        val suffix = UUID.randomUUID().toString().replace("-", "")
        val conflictingUsername = "taken$suffix"
        val candidateEmail = "candidate$suffix@example.test"
        users.saveAndFlush(
            UserEntity(
                username = conflictingUsername,
                passwordHash = passwordHasher.hash("seed password"),
                email = "seed$suffix@example.test",
                emailNormalized = "seed$suffix@example.test",
                accountStatus = AccountStatus.PENDING_VERIFICATION,
                passwordChangedAt = Instant.now(),
                createdAt = Instant.now(),
                updatedAt = Instant.now(),
            ),
        )
        val service = productionRateLimitedService()
        val firstFailure = runCatching {
            service.register(
                RegisterRequest(conflictingUsername, candidateEmail, "strong passphrase"),
                CLIENT_IP,
            )
        }.exceptionOrNull()
        assertInstanceOf(AuthException::class.java, firstFailure)
        assertEquals("AUTH_IDENTIFIER_CONFLICT", (firstFailure as AuthException).code)
        assertEquals(0, fakeEmailSender.messages.size)

        val corrected = runCatching {
            service.register(
                RegisterRequest("available$suffix", candidateEmail, "strong passphrase"),
                CLIENT_IP,
            )
        }
        println(
            "BUG01_RED first=${firstFailure::class.simpleName} mailAfterFirst=${fakeEmailSender.messages.size} " +
                "corrected=${corrected.exceptionOrNull()?.javaClass?.simpleName}",
        )
        assertTrue(
            corrected.isSuccess,
            "A conflict without mail must not consume the sixty-second send interval: ${corrected.exceptionOrNull()}",
        )
        assertEquals(candidateEmail, corrected.getOrThrow().email)
        assertEquals(1, fakeEmailSender.messages.size)

        val immediateResend = runCatching {
            service.resendVerification(ResendVerificationRequest(candidateEmail), CLIENT_IP)
        }.exceptionOrNull()
        assertInstanceOf(RateLimitException::class.java, immediateResend)
        assertEquals(1, fakeEmailSender.messages.size)
    }

    @Test
    fun `send interval rejection rolls back a new registration and challenge`() {
        fakeEmailSender.reset()
        val suffix = UUID.randomUUID().toString().replace("-", "")
        val username = "rollback$suffix"
        val email = "rollback$suffix@example.test"
        val limiter = productionRateLimiter()
        limiter.check(AuthAction.SEND_VERIFICATION, email, ROLLBACK_CLIENT_IP)

        val failure = runCatching {
            productionRateLimitedService().register(
                RegisterRequest(username, email, "strong passphrase"),
                ROLLBACK_CLIENT_IP,
            )
        }.exceptionOrNull()
        val persistedUser = users.findByEmailNormalized(email)
        val persistedChallenges = challenges.findAll().count { it.user.usernameNormalized == username }
        println(
            "BUG01_SEND_LIMIT_RED failure=${failure?.javaClass?.simpleName} " +
                "userPresent=${persistedUser != null} challenges=$persistedChallenges " +
                "mail=${fakeEmailSender.messages.size}",
        )
        assertInstanceOf(RateLimitException::class.java, failure)
        assertNull(persistedUser, "A rejected verification send must roll back the new user")
        assertEquals(0, persistedChallenges)
        assertEquals(0, fakeEmailSender.messages.size)
    }

    private fun productionRateLimitedService(): AuthService = AuthService(
        users = users,
        challenges = challenges,
        normalizer = normalizer,
        passwordHasher = passwordHasher,
        challengeService = challengeService,
        emailSender = fakeEmailSender,
        rateLimiter = productionRateLimiter(),
        transactionTemplate = transactionTemplate,
        clock = clock,
        sessionTokenService = sessionTokenService,
        currentUserProvider = currentUserProvider,
        emailDeliveryFailureReporter = deliveryFailureReporter,
        mailTaskDispatcher = mailTaskDispatcher,
    )

    private fun productionRateLimiter() = PostgresAuthRateLimiter(
        AuthRateLimitBucketTransaction(bucketRepository),
        keyHasher,
        properties,
        clock,
    )

    private companion object {
        const val CLIENT_IP = "203.0.113.41"
        const val ROLLBACK_CLIENT_IP = "203.0.113.42"
    }
}
