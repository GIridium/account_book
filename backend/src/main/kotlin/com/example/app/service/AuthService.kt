package com.example.app.service

import com.example.app.dto.RegisterRequest
import com.example.app.dto.ResendVerificationRequest
import com.example.app.dto.AuthTokenResponse
import com.example.app.dto.VerifyEmailRequest
import com.example.app.dto.LoginRequest
import com.example.app.dto.RefreshRequest
import com.example.app.dto.UserResponse
import com.example.app.exception.AuthException
import com.example.app.model.AccountStatus
import com.example.app.model.AuthChallengeType
import com.example.app.model.UserEntity
import com.example.app.repository.AuthChallengeRepository
import com.example.app.repository.UserRepository
import com.example.app.security.PasswordHasher
import com.example.app.security.CurrentUserProvider
import jakarta.mail.internet.InternetAddress
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import org.springframework.data.domain.PageRequest
import java.time.Clock

@Service
class AuthService(
    private val users: UserRepository,
    private val challenges: AuthChallengeRepository,
    private val normalizer: IdentifierNormalizer,
    private val passwordHasher: PasswordHasher,
    private val challengeService: AuthChallengeService,
    private val emailSender: EmailSender,
    private val rateLimiter: AuthRateLimiter,
    private val transactionTemplate: TransactionTemplate,
    private val clock: Clock,
    private val sessionTokenService: SessionTokenService,
    private val currentUserProvider: CurrentUserProvider,
    private val emailDeliveryFailureReporter: EmailDeliveryFailureReporter,
) {
    private val dummyPasswordHash = passwordHasher.hash("dummy authentication password")
    fun register(request: RegisterRequest, clientIp: String): UserResponse {
        val usernameNormalized = normalizer.username(request.username)
        val emailNormalized = normalizer.email(request.email)
        validateRegistration(request, usernameNormalized, emailNormalized)

        rateLimiter.check(AuthAction.REGISTER, emailNormalized, clientIp)
        rateLimiter.check(AuthAction.SEND_VERIFICATION, emailNormalized, clientIp)

        val passwordHash = passwordHasher.hash(request.password)
        val created = try {
            requireNotNull(transactionTemplate.execute {
                val now = clock.instant()
                val user = users.saveAndFlush(
                    UserEntity(
                        username = request.username.trim(),
                        usernameNormalized = usernameNormalized,
                        email = request.email.trim(),
                        emailNormalized = emailNormalized,
                        passwordHash = passwordHash,
                        nickname = request.nickname?.trim(),
                        accountStatus = AccountStatus.PENDING_VERIFICATION,
                        passwordChangedAt = now,
                        createdAt = now,
                        updatedAt = now,
                    )
                )
                val challenge = challengeService.create(user, AuthChallengeType.EMAIL_VERIFICATION)
                challenges.flush()
                Registered(user, challenge.code)
            })
        } catch (_: DataIntegrityViolationException) {
            throw identifierConflict()
        }

        try {
            emailSender.sendVerificationCode(emailNormalized, created.code)
        } catch (error: Exception) {
            emailDeliveryFailureReporter.report(
                EmailDeliveryAction.REGISTRATION_VERIFICATION,
                error,
            )
            throw AuthException(
                HttpStatus.SERVICE_UNAVAILABLE,
                "EMAIL_DELIVERY_UNAVAILABLE",
                "Verification email is temporarily unavailable",
            )
        }
        return UserResponse.from(created.user)
    }

    fun verifyEmail(request: VerifyEmailRequest, clientIp: String): AuthTokenResponse {
        rateLimiter.check(AuthAction.VERIFY_CHALLENGE, null, clientIp)
        val email = normalizer.email(request.email)
        val result = transactionTemplate.execute {
            val user = users.findByEmailNormalized(email) ?: return@execute VerificationResult.Invalid
            val challenge = challenges.findCurrentForUpdate(
                requireNotNull(user.id),
                AuthChallengeType.EMAIL_VERIFICATION,
                PageRequest.of(0, 1),
            ).firstOrNull() ?: return@execute VerificationResult.Invalid
            val now = clock.instant()
            if (
                user.accountStatus != AccountStatus.PENDING_VERIFICATION ||
                challenge.consumedAt != null ||
                !challenge.expiresAt.isAfter(now) ||
                challenge.attemptCount >= AuthChallengeService.MAX_FAILED_ATTEMPTS
            ) {
                return@execute VerificationResult.Invalid
            }
            if (!challengeService.matches(challenge, request.code)) {
                challenge.attemptCount += 1
                challenges.save(challenge)
                return@execute VerificationResult.Invalid
            }

            challenge.consumedAt = now
            user.accountStatus = AccountStatus.ACTIVE
            user.emailVerifiedAt = now
            user.updatedAt = now
            val credentials = sessionTokenService.createSession(
                user,
                request.deviceId,
                request.deviceName,
            )
            challenges.save(challenge)
            users.save(user)
            VerificationResult.Success(user, credentials)
        } ?: VerificationResult.Invalid

        if (result !is VerificationResult.Success) throw invalidChallenge()
        return sessionTokenService.response(result.user, result.credentials)
    }

    fun resendVerification(request: ResendVerificationRequest, clientIp: String) {
        val email = normalizer.email(request.email)
        rateLimiter.check(AuthAction.SEND_VERIFICATION, email, clientIp)
        val pending = transactionTemplate.execute {
            val user = users.findByEmailNormalized(email)
                ?.takeIf { it.accountStatus == AccountStatus.PENDING_VERIFICATION }
                ?: return@execute null
            val now = clock.instant()
            challenges.findCurrentForUpdate(
                requireNotNull(user.id),
                AuthChallengeType.EMAIL_VERIFICATION,
                PageRequest.of(0, 100),
            ).forEach { it.consumedAt = now }
            val created = challengeService.create(user, AuthChallengeType.EMAIL_VERIFICATION)
            challenges.flush()
            PendingEmail(email, created.code)
        }
        if (pending != null) {
            runCatching { emailSender.sendVerificationCode(pending.email, pending.code) }
        }
    }

    fun login(request: LoginRequest, clientIp: String): AuthTokenResponse {
        val identifier = normalizer.loginIdentifier(request.identifier)
        rateLimiter.check(AuthAction.LOGIN, identifier.value, clientIp)
        if (!validPasswordLength(request.password)) throw invalidCredentials()

        val user = if (identifier.email) {
            users.findByEmailNormalized(identifier.value)
        } else {
            users.findByUsernameNormalized(identifier.value)
        }
        val passwordMatches = passwordHasher.matches(
            request.password,
            user?.passwordHash ?: dummyPasswordHash,
        )
        if (!passwordMatches || user?.accountStatus != AccountStatus.ACTIVE) {
            throw invalidCredentials()
        }
        val credentials = requireNotNull(transactionTemplate.execute {
            sessionTokenService.createSession(user, request.deviceId, request.deviceName)
        })
        return sessionTokenService.response(user, credentials)
    }

    fun me(): UserResponse {
        val userId = currentUserProvider.currentUserId()
        val user = users.findById(userId).orElseThrow {
            AuthException(HttpStatus.NOT_FOUND, "RESOURCE_NOT_FOUND", "Resource not found")
        }
        return UserResponse.from(user)
    }

    fun refresh(request: RefreshRequest, clientIp: String): AuthTokenResponse =
        sessionTokenService.refresh(request.refreshToken, clientIp)

    private fun validateRegistration(
        request: RegisterRequest,
        usernameNormalized: String,
        emailNormalized: String,
    ) {
        requireCodePoints(usernameNormalized, 3, 50, "username")
        requireCodePoints(request.password, 10, 128, "password")
        require(emailNormalized.length <= 254) { "email is too long" }
        require(runCatching {
            InternetAddress(emailNormalized, true).validate()
        }.isSuccess && '@' in emailNormalized) { "email is invalid" }
        request.nickname?.let {
            val trimmed = it.trim()
            require(trimmed.isNotEmpty()) { "nickname must not be empty" }
            requireCodePoints(trimmed, 1, 50, "nickname")
        }
    }

    private fun requireCodePoints(value: String, min: Int, max: Int, field: String) {
        val count = value.codePointCount(0, value.length)
        require(count in min..max) { "$field length is invalid" }
    }

    private fun validPasswordLength(value: String): Boolean {
        val count = value.codePointCount(0, value.length)
        return count in 10..128
    }

    private fun identifierConflict() = AuthException(
        HttpStatus.CONFLICT,
        "AUTH_IDENTIFIER_CONFLICT",
        "Unable to create account with the supplied details",
    )

    private data class Registered(val user: UserEntity, val code: String)
    private data class PendingEmail(val email: String, val code: String)

    private sealed interface VerificationResult {
        data object Invalid : VerificationResult
        data class Success(
            val user: UserEntity,
            val credentials: SessionTokenService.SessionCredentials,
        ) : VerificationResult
    }

    private fun invalidChallenge() = AuthException(
        HttpStatus.BAD_REQUEST,
        "AUTH_CHALLENGE_INVALID",
        "The authentication challenge is invalid or expired",
    )

    private fun invalidCredentials() = AuthException(
        HttpStatus.UNAUTHORIZED,
        "AUTH_INVALID_CREDENTIALS",
        "Invalid identifier or password",
    )
}
