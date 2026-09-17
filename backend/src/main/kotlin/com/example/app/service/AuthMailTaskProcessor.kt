package com.example.app.service

import com.example.app.model.AccountStatus
import com.example.app.model.AuthChallengeType
import com.example.app.repository.AuthChallengeRepository
import com.example.app.repository.UserRepository
import org.springframework.data.domain.PageRequest
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock

@Service
class AuthMailTaskProcessor(
    private val users: UserRepository,
    private val challenges: AuthChallengeRepository,
    private val challengeService: AuthChallengeService,
    private val emailSender: EmailSender,
    private val failureReporter: EmailDeliveryFailureReporter,
    transactionManager: PlatformTransactionManager,
    private val clock: Clock,
) {
    private val transactionTemplate = TransactionTemplate(transactionManager).apply {
        propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW
    }

    fun process(task: AuthMailTask) {
        try {
            val pending = transactionTemplate.execute {
                val requiredStatus = when (task.type) {
                    AuthMailTaskType.VERIFICATION_RESEND -> AccountStatus.PENDING_VERIFICATION
                    AuthMailTaskType.PASSWORD_RESET -> AccountStatus.ACTIVE
                }
                val user = users.findByEmailNormalizedForUpdate(task.emailNormalized)
                    ?.takeIf { it.accountStatus == requiredStatus }
                    ?: return@execute null
                val challengeType = when (task.type) {
                    AuthMailTaskType.VERIFICATION_RESEND -> AuthChallengeType.EMAIL_VERIFICATION
                    AuthMailTaskType.PASSWORD_RESET -> AuthChallengeType.PASSWORD_RESET
                }
                val now = clock.instant()
                challenges.findCurrentForUpdate(
                    requireNotNull(user.id),
                    challengeType,
                    PageRequest.of(0, 100),
                ).forEach { it.consumedAt = now }
                val created = challengeService.create(user, challengeType)
                challenges.flush()
                PendingMail(task.type, task.emailNormalized, created.code)
            }
            if (pending != null) {
                when (pending.type) {
                    AuthMailTaskType.VERIFICATION_RESEND ->
                        emailSender.sendVerificationCode(pending.email, pending.code)
                    AuthMailTaskType.PASSWORD_RESET ->
                        emailSender.sendPasswordResetCode(pending.email, pending.code)
                }
            }
        } catch (error: Exception) {
            failureReporter.report(task.type.deliveryAction(), error)
        }
    }

    private fun AuthMailTaskType.deliveryAction(): EmailDeliveryAction = when (this) {
        AuthMailTaskType.VERIFICATION_RESEND -> EmailDeliveryAction.VERIFICATION_RESEND
        AuthMailTaskType.PASSWORD_RESET -> EmailDeliveryAction.PASSWORD_RESET
    }

    private data class PendingMail(
        val type: AuthMailTaskType,
        val email: String,
        val code: String,
    )
}
