package com.example.app.security

import org.springframework.security.crypto.argon2.Argon2PasswordEncoder
import org.springframework.stereotype.Component

@Component
class Argon2PasswordHasher : PasswordHasher {
    private val encoder = Argon2PasswordEncoder(
        16,
        32,
        1,
        19 * 1024,
        2,
    )

    override fun hash(rawPassword: String): String {
        validateLength(rawPassword)
        return encoder.encode(rawPassword)
    }

    override fun matches(rawPassword: String, encodedPassword: String): Boolean {
        validateLength(rawPassword)
        return encoder.matches(rawPassword, encodedPassword)
    }

    private fun validateLength(rawPassword: String) {
        val codePoints = rawPassword.codePointCount(0, rawPassword.length)
        require(codePoints in MIN_CODE_POINTS..MAX_CODE_POINTS) {
            "Password must contain between $MIN_CODE_POINTS and $MAX_CODE_POINTS Unicode code points"
        }
    }

    private companion object {
        const val MIN_CODE_POINTS = 10
        const val MAX_CODE_POINTS = 128
    }
}
