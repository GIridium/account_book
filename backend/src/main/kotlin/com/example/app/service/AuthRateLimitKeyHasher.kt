package com.example.app.service

import com.example.app.config.AuthProperties
import org.springframework.stereotype.Component
import java.nio.charset.StandardCharsets
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

@Component
class AuthRateLimitKeyHasher(
    private val properties: AuthProperties,
) {
    fun hash(dimension: String, rawKey: String): ByteArray =
        Mac.getInstance("HmacSHA256").run {
            init(
                SecretKeySpec(
                    properties.rateLimitPepper.toByteArray(StandardCharsets.UTF_8),
                    "HmacSHA256",
                )
            )
            doFinal("$dimension:$rawKey".toByteArray(StandardCharsets.UTF_8))
        }
}
