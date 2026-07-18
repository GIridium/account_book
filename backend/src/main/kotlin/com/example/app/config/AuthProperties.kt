package com.example.app.config

import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotEmpty
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.validation.annotation.Validated

@Validated
@ConfigurationProperties("auth")
data class AuthProperties(
    @field:NotBlank
    val jwtIssuer: String,
    @field:NotBlank
    val jwtAudience: String,
    @field:NotBlank
    val jwtActiveKid: String,
    @field:NotBlank
    val jwtPrivateKeyPkcs8: String,
    @field:Valid
    @field:NotEmpty
    val jwtPublicKeys: List<TrustedPublicKey>,
    @field:NotBlank
    val codePepper: String,
    @field:NotBlank
    val rateLimitPepper: String,
    val requireHttps: Boolean = true,
    @field:NotBlank
    val mailFrom: String,
    val smtpConnectionTimeoutMillis: Int = 5000,
    val smtpReadTimeoutMillis: Int = 5000,
    val smtpWriteTimeoutMillis: Int = 5000,
    val mailTaskThreads: Int = 4,
    val mailTaskQueueCapacity: Int = 256,
    @field:NotBlank
    val mailTaskThreadNamePrefix: String = "auth-mail-",
    val mailTaskShutdownAwaitSeconds: Int = 10,
    val trustedProxyAddresses: Set<String> = emptySet(),
    val rateLimits: RateLimitProperties = RateLimitProperties(),
) {
    fun validate(): AuthProperties = apply {
        require(jwtIssuer.isNotBlank()) { "Authentication issuer is required" }
        require(jwtAudience.isNotBlank()) { "Authentication audience is required" }
        require(jwtActiveKid.isNotBlank()) { "Authentication active kid is required" }
        require(jwtPrivateKeyPkcs8.isNotBlank()) { "Authentication private key is required" }
        require(jwtPublicKeys.isNotEmpty()) { "At least one authentication public key is required" }
        require(jwtPublicKeys.all { it.kid.isNotBlank() && it.x509.isNotBlank() }) {
            "Authentication public key entries must be complete"
        }
        require(codePepper.toByteArray(Charsets.UTF_8).size >= MINIMUM_PEPPER_BYTES) {
            "Authentication code pepper must be at least 32 UTF-8 bytes"
        }
        require(rateLimitPepper.toByteArray(Charsets.UTF_8).size >= MINIMUM_PEPPER_BYTES) {
            "Authentication rate limit pepper must be at least 32 UTF-8 bytes"
        }
        require(codePepper != rateLimitPepper) {
            "Authentication peppers must be purpose-specific"
        }
        require(mailFrom.isNotBlank()) { "Authentication mail sender is required" }
        require(
            listOf(
                smtpConnectionTimeoutMillis,
                smtpReadTimeoutMillis,
                smtpWriteTimeoutMillis,
            ).all { it in 1..MAXIMUM_SMTP_TIMEOUT_MILLIS }
        ) { "Authentication SMTP timeouts must be between 1 and 30000 milliseconds" }
        require(mailTaskThreads > 0) { "Authentication mail task thread count must be positive" }
        require(mailTaskQueueCapacity > 0) { "Authentication mail task queue capacity must be positive" }
        require(mailTaskThreadNamePrefix.isNotBlank()) {
            "Authentication mail task thread name prefix is required"
        }
        require(mailTaskShutdownAwaitSeconds > 0) {
            "Authentication mail task shutdown wait must be positive"
        }
        rateLimits.validate()
    }

    data class TrustedPublicKey(
        @field:NotBlank
        val kid: String,
        @field:NotBlank
        val x509: String,
    )

    private companion object {
        const val MINIMUM_PEPPER_BYTES = 32
        const val MAXIMUM_SMTP_TIMEOUT_MILLIS = 30_000
    }

    data class RateLimitProperties(
        val registerSubjectLimit: Int = 3,
        val registerIpLimit: Int = 20,
        val registerWindowSeconds: Long = 3600,
        val loginSubjectLimit: Int = 10,
        val loginIpLimit: Int = 30,
        val loginWindowSeconds: Long = 900,
        val sendVerificationSubjectLimit: Int = 3,
        val sendVerificationIpLimit: Int = 20,
        val sendVerificationWindowSeconds: Long = 3600,
        val sendVerificationMinimumIntervalSeconds: Long = 60,
        val forgotPasswordSubjectLimit: Int = 3,
        val forgotPasswordIpLimit: Int = 20,
        val forgotPasswordWindowSeconds: Long = 3600,
        val verifyChallengeIpLimit: Int = 30,
        val verifyChallengeWindowSeconds: Long = 900,
        val refreshSubjectLimit: Int = 10,
        val refreshIpLimit: Int = 60,
        val refreshWindowSeconds: Long = 60,
    ) {
        fun validate() {
            val positiveValues = listOf(
                registerSubjectLimit.toLong(),
                registerIpLimit.toLong(),
                registerWindowSeconds,
                loginSubjectLimit.toLong(),
                loginIpLimit.toLong(),
                loginWindowSeconds,
                sendVerificationSubjectLimit.toLong(),
                sendVerificationIpLimit.toLong(),
                sendVerificationWindowSeconds,
                sendVerificationMinimumIntervalSeconds,
                forgotPasswordSubjectLimit.toLong(),
                forgotPasswordIpLimit.toLong(),
                forgotPasswordWindowSeconds,
                verifyChallengeIpLimit.toLong(),
                verifyChallengeWindowSeconds,
                refreshSubjectLimit.toLong(),
                refreshIpLimit.toLong(),
                refreshWindowSeconds,
            )
            require(positiveValues.all { it > 0 }) {
                "Authentication rate limit values must all be positive"
            }
        }
    }
}
