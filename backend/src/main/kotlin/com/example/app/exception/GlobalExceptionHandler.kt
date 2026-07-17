package com.example.app.exception

import com.example.app.dto.ApiErrorResponse
import com.example.app.dto.FieldValidationError
import jakarta.servlet.http.HttpServletRequest
import org.slf4j.LoggerFactory
import org.springframework.http.HttpStatus
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.MethodArgumentNotValidException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.server.ResponseStatusException
import java.time.Instant

@RestControllerAdvice
class GlobalExceptionHandler {

    private val logger = LoggerFactory.getLogger(GlobalExceptionHandler::class.java)

    @ExceptionHandler(AuthException::class)
    fun handleAuthException(ex: AuthException): ResponseEntity<ApiErrorResponse> {
        val body = ApiErrorResponse(
            timestamp = Instant.now(),
            status = ex.status.value(),
            code = ex.code,
            error = ex.status.reasonPhrase,
            message = ex.message,
            fieldErrors = emptyList(),
        )
        return ResponseEntity(body, ex.status)
    }

    @ExceptionHandler(RateLimitException::class)
    fun handleRateLimitException(ex: RateLimitException): ResponseEntity<ApiErrorResponse> {
        val body = ApiErrorResponse(
            timestamp = Instant.now(),
            status = HttpStatus.TOO_MANY_REQUESTS.value(),
            code = "AUTH_RATE_LIMITED",
            error = HttpStatus.TOO_MANY_REQUESTS.reasonPhrase,
            message = "Too many requests",
            fieldErrors = emptyList(),
        )
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
            .header(HttpHeaders.RETRY_AFTER, ex.retryAfterSeconds.toString())
            .body(body)
    }

    @ExceptionHandler(ResponseStatusException::class)
    fun handleResponseStatusException(
        ex: ResponseStatusException,
        request: HttpServletRequest
    ): ResponseEntity<ApiErrorResponse> {
        val statusCode = ex.statusCode
        val status = HttpStatus.resolve(statusCode.value())
        val isServerError = statusCode.is5xxServerError

        if (isServerError) {
            logUnhandledException(request, ex)
        }

        val body = ApiErrorResponse(
            timestamp = Instant.now(),
            status = statusCode.value(),
            code = status?.name ?: "HTTP_${statusCode.value()}",
            error = status?.reasonPhrase ?: "HTTP Error",
            message = if (isServerError) INTERNAL_ERROR_MESSAGE else ex.reason ?: status?.reasonPhrase ?: "Request failed",
            fieldErrors = emptyList()
        )
        return ResponseEntity(body, statusCode)
    }

    @ExceptionHandler(MethodArgumentNotValidException::class)
    fun handleValidationExceptions(
        ex: MethodArgumentNotValidException
    ): ResponseEntity<ApiErrorResponse> {
        val fieldErrors = ex.bindingResult.fieldErrors
            .map {
                FieldValidationError(
                    field = it.field,
                    message = it.defaultMessage ?: "Invalid value"
                )
            }
            .sortedBy { it.field }

        val body = ApiErrorResponse(
            timestamp = Instant.now(),
            status = HttpStatus.BAD_REQUEST.value(),
            code = "VALIDATION_FAILED",
            error = HttpStatus.BAD_REQUEST.reasonPhrase,
            message = "Request validation failed",
            fieldErrors = fieldErrors
        )
        return ResponseEntity(body, HttpStatus.BAD_REQUEST)
    }

    @ExceptionHandler(IllegalArgumentException::class)
    fun handleInvalidArgument(): ResponseEntity<ApiErrorResponse> {
        val body = ApiErrorResponse(
            timestamp = Instant.now(),
            status = HttpStatus.BAD_REQUEST.value(),
            code = "VALIDATION_FAILED",
            error = HttpStatus.BAD_REQUEST.reasonPhrase,
            message = "Request validation failed",
            fieldErrors = emptyList(),
        )
        return ResponseEntity(body, HttpStatus.BAD_REQUEST)
    }

    @ExceptionHandler(Exception::class)
    fun handleGeneralException(
        ex: Exception,
        request: HttpServletRequest
    ): ResponseEntity<ApiErrorResponse> {
        logUnhandledException(request, ex)

        val body = ApiErrorResponse(
            timestamp = Instant.now(),
            status = HttpStatus.INTERNAL_SERVER_ERROR.value(),
            code = "INTERNAL_ERROR",
            error = HttpStatus.INTERNAL_SERVER_ERROR.reasonPhrase,
            message = INTERNAL_ERROR_MESSAGE,
            fieldErrors = emptyList()
        )
        return ResponseEntity(body, HttpStatus.INTERNAL_SERVER_ERROR)
    }

    private fun logUnhandledException(request: HttpServletRequest, ex: Exception) {
        logger.error(
            "Unhandled exception for {} {}",
            request.method,
            request.requestURI,
            ex
        )
    }

    private companion object {
        const val INTERNAL_ERROR_MESSAGE = "An unexpected error occurred"
    }
}

