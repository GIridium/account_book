package com.example.app.security

import com.example.app.dto.ApiErrorResponse
import com.fasterxml.jackson.databind.ObjectMapper
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.security.core.AuthenticationException
import org.springframework.security.web.AuthenticationEntryPoint
import org.springframework.stereotype.Component
import java.time.Clock

@Component
class AuthAuthenticationEntryPoint(
    private val objectMapper: ObjectMapper,
    private val clock: Clock,
) : AuthenticationEntryPoint {
    override fun commence(
        request: HttpServletRequest,
        response: HttpServletResponse,
        authException: AuthenticationException,
    ) {
        response.status = HttpStatus.UNAUTHORIZED.value()
        response.contentType = MediaType.APPLICATION_JSON_VALUE
        objectMapper.writeValue(
            response.outputStream,
            ApiErrorResponse(
                timestamp = clock.instant(),
                status = HttpStatus.UNAUTHORIZED.value(),
                code = "AUTHENTICATION_REQUIRED",
                error = HttpStatus.UNAUTHORIZED.reasonPhrase,
                message = "Authentication is required",
                fieldErrors = emptyList(),
            )
        )
    }
}
