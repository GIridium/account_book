package com.example.app.exception

import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.server.ResponseStatusException
import org.springframework.http.HttpStatus
import org.springframework.http.HttpHeaders

@WebMvcTest(controllers = [ErrorHandlingTestController::class])
@AutoConfigureMockMvc(addFilters = false)
@Import(GlobalExceptionHandler::class)
@ExtendWith(OutputCaptureExtension::class)
class GlobalExceptionHandlerTest {

    @Autowired
    private lateinit var mockMvc: MockMvc

    @Test
    fun `validation error uses stable typed response`() {
        mockMvc.perform(
            post("/test/error-handling/validation")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"name":""}""")
        )
            .andExpect(status().isBadRequest)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.timestamp").isString)
            .andExpect(jsonPath("$.status").value(400))
            .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
            .andExpect(jsonPath("$.error").value("Bad Request"))
            .andExpect(jsonPath("$.message").value("Request validation failed"))
            .andExpect(jsonPath("$.fieldErrors").isArray)
            .andExpect(jsonPath("$.fieldErrors[0].field").value("name"))
            .andExpect(jsonPath("$.fieldErrors[0].message").isString)
            .andExpect(jsonPath("$.trace").doesNotExist())
            .andExpect(jsonPath("$.stackTrace").doesNotExist())
            .andExpect(jsonPath("$.exception").doesNotExist())
    }

    @Test
    fun `controlled not found error keeps safe reason`() {
        mockMvc.perform(get("/test/error-handling/not-found"))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.status").value(404))
            .andExpect(jsonPath("$.code").value("NOT_FOUND"))
            .andExpect(jsonPath("$.error").value("Not Found"))
            .andExpect(jsonPath("$.message").value("Resource not found"))
            .andExpect(jsonPath("$.fieldErrors").isArray)
            .andExpect(jsonPath("$.fieldErrors[0]").doesNotExist())
    }

    @Test
    fun `unknown exception returns generic response and is logged server-side`(output: CapturedOutput) {
        val result = mockMvc.perform(get("/test/error-handling/unexpected"))
            .andExpect(status().isInternalServerError)
            .andExpect(jsonPath("$.status").value(500))
            .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
            .andExpect(jsonPath("$.error").value("Internal Server Error"))
            .andExpect(jsonPath("$.message").value("An unexpected error occurred"))
            .andExpect(jsonPath("$.fieldErrors").isArray)
            .andExpect(jsonPath("$.fieldErrors[0]").doesNotExist())
            .andExpect(jsonPath("$.trace").doesNotExist())
            .andExpect(jsonPath("$.stackTrace").doesNotExist())
            .andExpect(jsonPath("$.exception").doesNotExist())
            .andReturn()

        val responseBody = result.response.contentAsString
        assertFalse(responseBody.contains(INTERNAL_DETAIL))
        assertFalse(responseBody.contains("IllegalStateException"))
        assertFalse(responseBody.contains("java.lang"))
        assertTrue(output.all.contains("Unhandled exception for GET /test/error-handling/unexpected"))
        assertTrue(output.all.contains("IllegalStateException"))
    }

    @Test
    fun `rate limit error returns generic 429 and integer retry after`() {
        mockMvc.perform(get("/test/error-handling/rate-limit"))
            .andExpect(status().isTooManyRequests)
            .andExpect(jsonPath("$.code").value("AUTH_RATE_LIMITED"))
            .andExpect(jsonPath("$.message").value("Too many requests"))
            .andExpect(header().string(HttpHeaders.RETRY_AFTER, "60"))
    }

    private companion object {
        const val INTERNAL_DETAIL = "internal persistence detail that must not reach the client"
    }
}

@RestController
@RequestMapping("/test/error-handling")
internal class ErrorHandlingTestController {

    @PostMapping("/validation")
    fun validation(@Valid @RequestBody request: ErrorHandlingTestRequest): Map<String, String> =
        mapOf("name" to request.name)

    @GetMapping("/not-found")
    fun notFound(): Nothing =
        throw ResponseStatusException(HttpStatus.NOT_FOUND, "Resource not found")

    @GetMapping("/unexpected")
    fun unexpected(): Nothing =
        throw IllegalStateException(
            "internal persistence detail that must not reach the client"
        )

    @GetMapping("/rate-limit")
    fun rateLimit(): Nothing = throw RateLimitException(60)
}

internal data class ErrorHandlingTestRequest(
    @field:NotBlank
    val name: String
)
