package com.example.app.service

import com.example.app.config.AuthProperties
import com.example.app.model.AuthChallengeEntity
import com.example.app.model.AuthChallengeType
import com.example.app.model.UserEntity
import com.example.app.repository.AuthChallengeRepository
import org.springframework.stereotype.Service
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Clock
import java.time.Duration
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

@Service
class AuthChallengeService(
    private val repository: AuthChallengeRepository,
    properties: AuthProperties,
    private val clock: Clock,
) {
    private val random = SecureRandom()
    private val key = SecretKeySpec(properties.codePepper.toByteArray(Charsets.UTF_8), HMAC_ALGORITHM)

    fun create(user: UserEntity, type: AuthChallengeType): CreatedChallenge {
        val id = UUID.randomUUID()
        val code = random.nextInt(1_000_000).toString().padStart(6, '0')
        val now = clock.instant()
        val entity = repository.save(
            AuthChallengeEntity(
                id = id,
                user = user,
                type = type,
                codeMac = mac(id, type, code),
                createdAt = now,
                expiresAt = now.plus(CHALLENGE_TTL),
                lastSentAt = now,
            )
        )
        return CreatedChallenge(entity, code)
    }

    fun matches(challenge: AuthChallengeEntity, code: String): Boolean =
        MessageDigest.isEqual(challenge.codeMac, mac(challenge.id, challenge.type, code))

    private fun mac(id: UUID, type: AuthChallengeType, code: String): ByteArray {
        val idBytes = ByteBuffer.allocate(16)
            .putLong(id.mostSignificantBits)
            .putLong(id.leastSignificantBits)
            .array()
        return Mac.getInstance(HMAC_ALGORITHM).apply { init(key) }.doFinal(
            idBytes + type.name.toByteArray(Charsets.UTF_8) + code.toByteArray(Charsets.UTF_8)
        )
    }

    data class CreatedChallenge(val entity: AuthChallengeEntity, val code: String)

    companion object {
        const val MAX_FAILED_ATTEMPTS = 5
        val CHALLENGE_TTL: Duration = Duration.ofMinutes(10)
        private const val HMAC_ALGORITHM = "HmacSHA256"
    }
}
