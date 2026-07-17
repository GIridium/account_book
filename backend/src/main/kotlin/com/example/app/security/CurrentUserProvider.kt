package com.example.app.security

import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken
import org.springframework.stereotype.Component
import java.util.UUID

interface CurrentUserProvider {
    fun currentUserId(): Long
    fun currentSessionId(): UUID
}

@Component
class SecurityContextCurrentUserProvider : CurrentUserProvider {
    override fun currentUserId(): Long =
        currentToken().token.subject.toLongOrNull()
            ?.takeIf { it > 0 }
            ?: throw IllegalStateException("Authenticated user subject is invalid")

    override fun currentSessionId(): UUID =
        try {
            UUID.fromString(currentToken().token.getClaimAsString("sid"))
        } catch (_: Exception) {
            throw IllegalStateException("Authenticated session claim is invalid")
        }

    private fun currentToken(): JwtAuthenticationToken =
        SecurityContextHolder.getContext().authentication as? JwtAuthenticationToken
            ?: throw IllegalStateException("JWT authentication is required")
}
