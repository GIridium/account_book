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
        require(codePepper.isNotBlank()) { "Authentication code pepper is required" }
        require(rateLimitPepper.isNotBlank()) { "Authentication rate limit pepper is required" }
        require(mailFrom.isNotBlank()) { "Authentication mail sender is required" }
    }

    data class TrustedPublicKey(
        @field:NotBlank
        val kid: String,
        @field:NotBlank
        val x509: String,
    )
}
