package com.example.app.service

import org.springframework.stereotype.Component
import java.text.Normalizer
import java.util.Locale

@Component
class IdentifierNormalizer {
    fun username(value: String): String {
        val normalized = Normalizer.normalize(value, Normalizer.Form.NFKC)
            .trim()
            .lowercase(Locale.ROOT)
        require('@' !in normalized) { "Username must not contain @" }
        return normalized
    }

    fun email(value: String): String = value.trim().lowercase(Locale.ROOT)

    fun loginIdentifier(value: String): NormalizedIdentifier =
        if ('@' in value) {
            NormalizedIdentifier(email(value), true)
        } else {
            NormalizedIdentifier(username(value), false)
        }

    data class NormalizedIdentifier(val value: String, val email: Boolean)
}
