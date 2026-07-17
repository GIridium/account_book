package com.example.app.service

import com.example.app.dto.AuthTokenResponse
import com.example.app.dto.ChangePasswordRequest
import com.example.app.dto.ForgotPasswordRequest
import com.example.app.dto.ResetPasswordRequest
import com.example.app.exception.AuthException
import com.example.app.model.AccountStatus
import com.example.app.model.AuthChallengeType
import com.example.app.model.SessionRevokeReason
import com.example.app.repository.AuthChallengeRepository
import com.example.app.repository.UserRepository
import com.example.app.security.CurrentUserProvider
import com.example.app.security.PasswordHasher
import org.springframework.data.domain.PageRequest
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock

@Service
class PasswordService(
    private val users: UserRepository,
    private val challenges: AuthChallengeRepository,
    private val normalizer: IdentifierNormalizer,
    private val passwordHasher: PasswordHasher,
    private val challengeService: AuthChallengeService,
    private val emailSender: EmailSender,
    private val rateLimiter: AuthRateLimiter,
    private val sessionTokenService: SessionTokenService,
    private val currentUserProvider: CurrentUserProvider,
    private val transactionTemplate: TransactionTemplate,
    private val clock: Clock,
) {
    fun logout() {
        sessionTokenService.revokeCurrentSession(
            currentUserProvider.currentUserId(),
            currentUserProvider.currentSessionId(),
            SessionRevokeReason.LOGOUT,
        )
    }

    fun logoutAll() {
        sessionTokenService.revokeAllSessions(
            currentUserProvider.currentUserId(),
            SessionRevokeReason.LOGOUT_ALL,
        )
    }

    fun changePassword(request: ChangePasswordRequest): AuthTokenResponse {
        val userId = currentUserProvider.currentUserId()
        val sessionId = currentUserProvider.currentSessionId()
        validatePassword(request.newPassword)
        val user = users.findById(userId).orElseThrow { currentPasswordInvalid() }
        if (!passwordHasher.matches(request.currentPassword, user.passwordHash)) {
            throw currentPasswordInvalid()
        }
        val newHash = passwordHasher.hash(request.newPassword)
        val changed = requireNotNull(transactionTemplate.execute {
            val device = sessionTokenService.currentDeviceForUpdate(userId, sessionId)
            val managedUser = users.findById(userId).orElseThrow { currentPasswordInvalid() }
            val now = clock.instant()
            sessionTokenService.revokeAllSessionsInCurrentTransaction(
                userId,
                SessionRevokeReason.PASSWORD_CHANGED,
                now,
            )
            managedUser.passwordHash = newHash
            managedUser.passwordChangedAt = now
            managedUser.updatedAt = now
            users.save(managedUser)
            val credentials = sessionTokenService.createSessionFromStoredDevice(
                managedUser,
                device.deviceIdHash,
                device.deviceName,
            )
            Changed(managedUser, credentials)
        })
        return sessionTokenService.response(changed.user, changed.credentials)
    }

    fun forgotPassword(request: ForgotPasswordRequest, clientIp: String) {
        val email = normalizer.email(request.email)
        rateLimiter.check(AuthAction.FORGOT_PASSWORD, email, clientIp)
        val pending = transactionTemplate.execute {
            val user = users.findByEmailNormalized(email)
                ?.takeIf { it.accountStatus == AccountStatus.ACTIVE }
                ?: return@execute null
            val now = clock.instant()
            challenges.findCurrentForUpdate(
                requireNotNull(user.id),
                AuthChallengeType.PASSWORD_RESET,
                PageRequest.of(0, 100),
            ).forEach { it.consumedAt = now }
            val created = challengeService.create(user, AuthChallengeType.PASSWORD_RESET)
            challenges.flush()
            PendingEmail(email, created.code)
        }
        if (pending != null) {
            runCatching { emailSender.sendPasswordResetCode(pending.email, pending.code) }
        }
    }

    fun resetPassword(request: ResetPasswordRequest, clientIp: String) {
        rateLimiter.check(AuthAction.VERIFY_CHALLENGE, null, clientIp)
        validatePassword(request.newPassword)
        val email = normalizer.email(request.email)
        val result = transactionTemplate.execute {
            val user = users.findByEmailNormalized(email)
                ?.takeIf { it.accountStatus == AccountStatus.ACTIVE }
                ?: return@execute ResetResult.Invalid
            val challenge = challenges.findCurrentForUpdate(
                requireNotNull(user.id),
                AuthChallengeType.PASSWORD_RESET,
                PageRequest.of(0, 1),
            ).firstOrNull() ?: return@execute ResetResult.Invalid
            val now = clock.instant()
            if (
                challenge.consumedAt != null ||
                !challenge.expiresAt.isAfter(now) ||
                challenge.attemptCount >= AuthChallengeService.MAX_FAILED_ATTEMPTS
            ) return@execute ResetResult.Invalid
            if (!challengeService.matches(challenge, request.code)) {
                challenge.attemptCount += 1
                challenges.save(challenge)
                return@execute ResetResult.Invalid
            }

            val newHash = passwordHasher.hash(request.newPassword)
            challenge.consumedAt = now
            user.passwordHash = newHash
            user.passwordChangedAt = now
            user.updatedAt = now
            sessionTokenService.revokeAllSessionsInCurrentTransaction(
                requireNotNull(user.id),
                SessionRevokeReason.PASSWORD_RESET,
                now,
            )
            challenges.save(challenge)
            users.save(user)
            ResetResult.Success
        } ?: ResetResult.Invalid
        if (result != ResetResult.Success) throw invalidChallenge()
    }

    fun disableUser(userId: Long) {
        transactionTemplate.executeWithoutResult {
            val user = users.findById(userId).orElseThrow()
            val now = clock.instant()
            user.accountStatus = AccountStatus.DISABLED
            user.updatedAt = now
            users.save(user)
            sessionTokenService.revokeAllSessionsInCurrentTransaction(
                userId,
                SessionRevokeReason.ACCOUNT_DISABLED,
                now,
            )
        }
    }

    private fun validatePassword(value: String) {
        val count = value.codePointCount(0, value.length)
        require(count in 10..128) { "password length is invalid" }
    }

    private fun currentPasswordInvalid() = AuthException(
        HttpStatus.BAD_REQUEST,
        "AUTH_CURRENT_PASSWORD_INVALID",
        "Current password is invalid",
    )

    private fun invalidChallenge() = AuthException(
        HttpStatus.BAD_REQUEST,
        "AUTH_CHALLENGE_INVALID",
        "The authentication challenge is invalid or expired",
    )

    private data class PendingEmail(val email: String, val code: String)
    private data class Changed(
        val user: com.example.app.model.UserEntity,
        val credentials: SessionTokenService.SessionCredentials,
    )
    private sealed interface ResetResult {
        data object Invalid : ResetResult
        data object Success : ResetResult
    }
}
