package com.example.app.service

import com.example.app.config.AuthProperties
import jakarta.mail.Session
import jakarta.mail.internet.MimeMessage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.mail.MailSendException
import org.springframework.mail.javamail.JavaMailSender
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
        EmailDeliveryFailureReporter().report(
            EmailDeliveryAction.REGISTRATION_VERIFICATION,
            MailSendException(marker),
        )

        assertTrue(output.out.contains("REGISTRATION_VERIFICATION"))
        assertTrue(output.out.contains("UNKNOWN"))
        assertFalse(output.out.contains(marker))
    }

    @Test
    fun `smtp sender exposes only fixed delivery exception message`() {
        val javaMailSender = mock<JavaMailSender>()
        val message = MimeMessage(Session.getInstance(Properties()))
        `when`(javaMailSender.createMimeMessage()).thenReturn(message)
        doThrow(MailSendException("sensitive transport detail"))
            .`when`(javaMailSender).send(message)

        val error = assertThrows(com.example.app.exception.EmailDeliveryException::class.java) {
            SmtpEmailSender(javaMailSender, authProperties())
                .sendVerificationCode("alice@example.com", "012345")
        }
        assertEquals("Email delivery failed", error.message)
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
