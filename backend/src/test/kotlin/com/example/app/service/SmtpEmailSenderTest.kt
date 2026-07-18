package com.example.app.service

import com.example.app.config.AuthProperties
import jakarta.mail.Session
import jakarta.mail.internet.MimeMessage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.springframework.mail.javamail.JavaMailSender
import java.util.Properties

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

    private fun authProperties() = AuthProperties(
        jwtIssuer = "issuer",
        jwtAudience = "audience",
        jwtActiveKid = "kid",
        jwtPrivateKeyPkcs8 = "private",
        jwtPublicKeys = listOf(AuthProperties.TrustedPublicKey("kid", "public")),
        codePepper = "code-pepper",
        rateLimitPepper = "rate-pepper",
        requireHttps = false,
        mailFrom = "noreply@example.test",
    )
}
