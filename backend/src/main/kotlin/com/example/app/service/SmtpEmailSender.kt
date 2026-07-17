package com.example.app.service

import com.example.app.config.AuthProperties
import org.springframework.mail.javamail.JavaMailSender
import org.springframework.mail.javamail.MimeMessageHelper
import org.springframework.stereotype.Service

@Service
class SmtpEmailSender(
    private val mailSender: JavaMailSender,
    private val properties: AuthProperties,
) : EmailSender {
    override fun sendVerificationCode(email: String, code: String) {
        send(email, "Verify your email", "Your verification code is: $code")
    }

    override fun sendPasswordResetCode(email: String, code: String) {
        send(email, "Reset your password", "Your password reset code is: $code")
    }

    private fun send(email: String, subject: String, text: String) {
        val message = mailSender.createMimeMessage()
        MimeMessageHelper(message, false, Charsets.UTF_8.name()).apply {
            setFrom(properties.mailFrom)
            setTo(email)
            setSubject(subject)
            setText(text, false)
        }
        mailSender.send(message)
    }
}
