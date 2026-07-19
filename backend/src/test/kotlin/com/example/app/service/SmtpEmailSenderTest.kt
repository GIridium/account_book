package com.example.app.service

import com.example.app.config.AuthProperties
import com.example.app.exception.EmailDeliveryException
import com.example.app.exception.EmailDeliveryFailureCategory
import jakarta.mail.MessagingException
import jakarta.mail.Session
import jakarta.mail.internet.MimeMessage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.mail.MailAuthenticationException
import org.springframework.mail.MailSendException
import org.springframework.mail.javamail.JavaMailSender
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.util.Properties

@ExtendWith(OutputCaptureExtension::class)
class SmtpEmailSenderTest {
    @Test
    fun `smtp sender delegates to JavaMailSender without network access`() {
        val javaMailSender = mock<JavaMailSender>()
        val message = MimeMessage(Session.getInstance(Properties()))
        `when`(javaMailSender.createMimeMessage()).thenReturn(message)
        val sender = SmtpEmailSender(javaMailSender, authProperties())

        sender.sendVerificationCode("alice@example.com", "012345")

        verify(javaMailSender).send(message)
        assertEquals("alice@example.com", message.allRecipients.single().toString())
        assertEquals("Verify your email", message.subject)
    }

    @Test
    fun `authentication properties expose finite smtp timeout configuration`() {
        val fields = AuthProperties::class.java.declaredFields.map { it.name }.toSet()
        assertTrue("smtpConnectionTimeoutMillis" in fields)
        assertTrue("smtpReadTimeoutMillis" in fields)
        assertTrue("smtpWriteTimeoutMillis" in fields)
    }

    @Test
    fun `smtp timeout values outside the safe range are rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            authProperties(connectionTimeout = 0).validate()
        }
        assertThrows(IllegalArgumentException::class.java) {
            authProperties(readTimeout = 30_001).validate()
        }
        assertThrows(IllegalArgumentException::class.java) {
            authProperties(writeTimeout = 0).validate()
        }
        authProperties().validate()
    }

    @Test
    fun `mail failure telemetry excludes original exception message`(output: CapturedOutput) {
        val marker = "sensitive-mail-marker"
        val error = sendFailure(MailSendException(marker))
        EmailDeliveryFailureReporter().report(
            EmailDeliveryAction.REGISTRATION_VERIFICATION,
            error,
        )

        assertTrue(output.out.contains("REGISTRATION_VERIFICATION"))
        assertTrue(output.out.contains("TRANSPORT"))
        assertFalse(output.out.contains(marker))
        assertFalse(output.err.contains(marker))
    }

    @Test
    fun `mail send failed messages classify nested connection timeout`() {
        val error = sendFailure(
            MailSendException(
                mapOf(Any() to ConnectException("sensitive connection timeout marker"))
            )
        )

        assertDeliveryFailure(error, EmailDeliveryFailureCategory.CONNECTION_TIMEOUT)
    }

    @Test
    fun `messaging next exception classifies nested read timeout`() {
        val messaging = MessagingException("sensitive transport marker").apply {
            setNextException(SocketTimeoutException("sensitive read timeout marker"))
        }
        val error = sendFailure(MailSendException(mapOf(Any() to messaging)))

        assertDeliveryFailure(error, EmailDeliveryFailureCategory.READ_TIMEOUT)
    }

    @Test
    fun `nested write timeout has priority over connection and read timeout`() {
        val error = sendFailure(
            MailSendException(
                mapOf(
                    Any() to ConnectException("connection timeout"),
                    Any() to SocketTimeoutException("read timeout"),
                    Any() to SocketTimeoutException("sensitive write timeout marker"),
                )
            )
        )

        assertDeliveryFailure(error, EmailDeliveryFailureCategory.WRITE_TIMEOUT)
    }

    @Test
    fun `authentication has highest classification priority`() {
        val error = sendFailure(
            MailSendException(
                mapOf(
                    Any() to SocketTimeoutException("write timeout"),
                    Any() to MailAuthenticationException("sensitive authentication marker"),
                )
            )
        )

        assertDeliveryFailure(error, EmailDeliveryFailureCategory.AUTHENTICATION)
    }

    @Test
    fun `ordinary mail exception is transport and unknown runtime is unknown`() {
        assertDeliveryFailure(
            sendFailure(MailSendException("sensitive transport marker")),
            EmailDeliveryFailureCategory.TRANSPORT,
        )
        assertDeliveryFailure(
            sendFailure(IllegalStateException("sensitive unknown marker")),
            EmailDeliveryFailureCategory.UNKNOWN,
        )
    }

    @Test
    fun `message construction failures are isolated from transport failures`() {
        val javaMailSender = mock<JavaMailSender>()
        `when`(javaMailSender.createMimeMessage())
            .thenThrow(IllegalStateException("sensitive message build marker"))

        val error = assertThrows(EmailDeliveryException::class.java) {
            SmtpEmailSender(javaMailSender, authProperties())
                .sendVerificationCode("alice@example.com", "012345")
        }

        assertDeliveryFailure(error, EmailDeliveryFailureCategory.MESSAGE_BUILD)
    }

    @Test
    fun `cyclic throwable graph terminates without retaining original exception`() {
        val first = IllegalStateException("sensitive first marker")
        val second = IllegalStateException("sensitive second marker")
        first.initCause(second)
        second.initCause(first)

        val error = sendFailure(first)

        assertDeliveryFailure(error, EmailDeliveryFailureCategory.UNKNOWN)
    }

    private fun sendFailure(failure: Exception): EmailDeliveryException {
        val javaMailSender = mock<JavaMailSender>()
        val message = MimeMessage(Session.getInstance(Properties()))
        `when`(javaMailSender.createMimeMessage()).thenReturn(message)
        doThrow(failure).`when`(javaMailSender).send(message)

        return assertThrows(EmailDeliveryException::class.java) {
            SmtpEmailSender(javaMailSender, authProperties())
                .sendVerificationCode("alice@example.com", "012345")
        }
    }

    private fun assertDeliveryFailure(
        error: EmailDeliveryException,
        expected: EmailDeliveryFailureCategory,
    ) {
        assertEquals("Email delivery failed", error.message)
        assertEquals(expected, error.category)
        assertNull(error.cause)
    }

    private fun authProperties(
        connectionTimeout: Int = 5000,
        readTimeout: Int = 5000,
        writeTimeout: Int = 5000,
    ) = AuthProperties(
        jwtIssuer = "issuer",
        jwtAudience = "audience",
        jwtActiveKid = "kid",
        jwtPrivateKeyPkcs8 = "private",
        jwtPublicKeys = listOf(AuthProperties.TrustedPublicKey("kid", "public")),
        codePepper = "smtp-test-code-pepper-32-bytes!!",
        rateLimitPepper = "smtp-test-rate-pepper-32-bytes!!",
        requireHttps = false,
        mailFrom = "noreply@example.test",
        smtpConnectionTimeoutMillis = connectionTimeout,
        smtpReadTimeoutMillis = readTimeout,
        smtpWriteTimeoutMillis = writeTimeout,
    )
}
