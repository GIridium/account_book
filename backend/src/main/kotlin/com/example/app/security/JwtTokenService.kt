package com.example.app.security

import com.example.app.config.AuthProperties
import com.nimbusds.jose.JOSEObjectType
import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.JWSHeader
import com.nimbusds.jose.crypto.RSASSASigner
import com.nimbusds.jose.crypto.RSASSAVerifier
import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.SignedJWT
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.security.oauth2.jwt.JwtException
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.Date
import java.util.UUID

@Component
class JwtTokenService(
    private val properties: AuthProperties,
    private val keyMaterial: JwtKeyMaterial,
    private val clock: Clock,
) : JwtDecoder {
    fun issueAccessToken(userId: Long, sessionId: UUID): IssuedAccessToken {
        val issuedAt = clock.instant()
        val expiresAt = issuedAt.plusSeconds(ACCESS_TOKEN_SECONDS)
        val claims = JWTClaimsSet.Builder()
            .issuer(properties.jwtIssuer)
            .audience(properties.jwtAudience)
            .subject(userId.toString())
            .claim("sid", sessionId.toString())
            .jwtID(UUID.randomUUID().toString())
            .issueTime(Date.from(issuedAt))
            .notBeforeTime(Date.from(issuedAt))
            .expirationTime(Date.from(expiresAt))
            .claim("scope", ACCESS_SCOPE)
            .build()
        val signed = SignedJWT(
            JWSHeader.Builder(JWSAlgorithm.RS256)
                .type(ACCESS_TOKEN_TYPE)
                .keyID(keyMaterial.activeKid)
                .build(),
            claims,
        )
        signed.sign(RSASSASigner(keyMaterial.privateKey))
        return IssuedAccessToken(
            value = signed.serialize(),
            expiresAt = expiresAt,
            expiresInSeconds = ACCESS_TOKEN_SECONDS,
        )
    }

    override fun decode(token: String): Jwt {
        try {
            val signed = SignedJWT.parse(token)
            val header = signed.header
            require(header.algorithm == JWSAlgorithm.RS256)
            require(header.type == ACCESS_TOKEN_TYPE)
            val kid = requireNotNull(header.keyID)
            val publicKey = requireNotNull(keyMaterial.publicKeys[kid])
            require(signed.verify(RSASSAVerifier(publicKey)))

            val claims = signed.jwtClaimsSet
            val issuedAt = requireNotNull(claims.issueTime).toInstant()
            val notBefore = requireNotNull(claims.notBeforeTime).toInstant()
            val expiresAt = requireNotNull(claims.expirationTime).toInstant()
            val now = clock.instant()

            require(claims.issuer == properties.jwtIssuer)
            require(claims.audience?.contains(properties.jwtAudience) == true)
            require(claims.subject?.toLongOrNull()?.let { it > 0 } == true)
            UUID.fromString(claims.getStringClaim("sid"))
            UUID.fromString(requireNotNull(claims.jwtid))
            require(claims.getStringClaim("scope") == ACCESS_SCOPE)
            require(Duration.between(issuedAt, expiresAt).seconds == ACCESS_TOKEN_SECONDS)
            require(!issuedAt.isAfter(now.plusSeconds(CLOCK_SKEW_SECONDS)))
            require(!notBefore.isAfter(now.plusSeconds(CLOCK_SKEW_SECONDS)))
            require(!expiresAt.isBefore(now.minusSeconds(CLOCK_SKEW_SECONDS)))

            return Jwt.withTokenValue(token)
                .headers { headers ->
                    headers["alg"] = header.algorithm.name
                    headers["typ"] = header.type.type
                    headers["kid"] = kid
                }
                .claims { jwtClaims ->
                    jwtClaims["iss"] = claims.issuer
                    jwtClaims["aud"] = claims.audience
                    jwtClaims["sub"] = claims.subject
                    jwtClaims["sid"] = claims.getStringClaim("sid")
                    jwtClaims["jti"] = claims.jwtid
                    jwtClaims["iat"] = issuedAt
                    jwtClaims["nbf"] = notBefore
                    jwtClaims["exp"] = expiresAt
                    jwtClaims["scope"] = claims.getStringClaim("scope")
                }
                .issuedAt(issuedAt)
                .expiresAt(expiresAt)
                .build()
        } catch (_: Exception) {
            throw JwtException("Invalid access token")
        }
    }

    data class IssuedAccessToken(
        val value: String,
        val expiresAt: Instant,
        val expiresInSeconds: Long,
    )

    private companion object {
        val ACCESS_TOKEN_TYPE = JOSEObjectType("at+jwt")
        const val ACCESS_TOKEN_SECONDS = 900L
        const val CLOCK_SKEW_SECONDS = 30L
        const val ACCESS_SCOPE = "account:read account:write"
    }
}
