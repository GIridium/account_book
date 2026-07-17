package com.example.app.auth

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.example.app.support.PostgresIntegrationTest
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.post
import java.util.Base64
import java.util.UUID

@PostgresIntegrationTest
class AuthenticationSecretLeakTest {
    @Autowired lateinit var mockMvc: MockMvc

    @Test
    fun `invalid refresh secret is absent from response and application logs`() {
        val secret = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(ByteArray(32) { 91 })
        val rawToken = "rt_${UUID.randomUUID()}.$secret"
        val root = LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME) as Logger
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        root.addAppender(appender)
        try {
            val response = mockMvc.post("/api/auth/refresh") {
                contentType = MediaType.APPLICATION_JSON
                content = """{"refreshToken":"$rawToken"}"""
            }.andExpect {
                status { isUnauthorized() }
                jsonPath("$.code") { value("AUTH_REAUTHENTICATION_REQUIRED") }
            }.andReturn().response.contentAsString

            assertFalse(response.contains(secret))
            assertFalse(
                appender.list
                    .filter { it.level.isGreaterOrEqual(Level.INFO) }
                    .any { it.formattedMessage.contains(secret) || it.formattedMessage.contains(rawToken) }
            )
        } finally {
            root.detachAppender(appender)
            appender.stop()
        }
    }
}
