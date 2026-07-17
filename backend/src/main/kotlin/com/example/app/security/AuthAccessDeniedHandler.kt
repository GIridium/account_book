package com.example.app.security

import com.example.app.dto.ApiErrorResponse
import com.fasterxml.jackson.databind.ObjectMapper
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.security.access.AccessDeniedException
import org.springframework.security.web.access.AccessDeniedHandler
import org.springframework.stereotype.Component
import java.time.Clock

@Component
class AuthAccessDeniedHandler(
    private val objectMapper: ObjectMapper,
    private val clock: Clock,
) : AccessDeniedHandler {
    override fun handle(
        request: HttpServletRequest,
        response: HttpServletResponse,
        accessDeniedException: AccessDeniedException,
    ) {
        response.status = HttpStatus.FORBIDDEN.value()
        response.contentType = MediaType.APPLICATION_JSON_VALUE
        objectMapper.writeValue(
            response.outputStream,
            ApiErrorResponse(
                timestamp = clock.instant(),
                status = HttpStatus.FORBIDDEN.value(),
                code = "ACCESS_DENIED",
                error = HttpStatus.FORBIDDEN.reasonPhrase,
                message = "Access is denied",
                fieldErrors = emptyList(),
            )
        )
    }
}
