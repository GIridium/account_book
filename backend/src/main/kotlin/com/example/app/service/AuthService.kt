package com.example.app.service

import com.example.app.dto.RegisterRequest
import com.example.app.dto.UserResponse
import com.example.app.exception.AuthException
import com.example.app.model.AccountStatus
import com.example.app.model.AuthChallengeType
import com.example.app.model.UserEntity
import com.example.app.repository.AuthChallengeRepository
import com.example.app.repository.UserRepository
import com.example.app.security.PasswordHasher
import jakarta.mail.internet.InternetAddress
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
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
) {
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
        } catch (_: Exception) {
            throw AuthException(
                HttpStatus.SERVICE_UNAVAILABLE,
                "EMAIL_DELIVERY_UNAVAILABLE",
                "Verification email is temporarily unavailable",
            )
        }
        return UserResponse.from(created.user)
    }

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

    private fun identifierConflict() = AuthException(
        HttpStatus.CONFLICT,
        "AUTH_IDENTIFIER_CONFLICT",
        "Unable to create account with the supplied details",
    )

    private data class Registered(val user: UserEntity, val code: String)
}
