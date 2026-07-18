package com.example.app.service

import com.example.app.config.AuthProperties
import com.example.app.exception.EmailDeliveryException
import com.example.app.exception.EmailDeliveryFailureCategory
import org.springframework.mail.MailAuthenticationException
import org.springframework.mail.MailException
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
        try {
            val message = mailSender.createMimeMessage()
            MimeMessageHelper(message, false, Charsets.UTF_8.name()).apply {
                setFrom(properties.mailFrom)
                setTo(email)
                setSubject(subject)
                setText(text, false)
            }
            mailSender.send(message)
        } catch (error: Exception) {
            throw EmailDeliveryException(classify(error), error)
        }
    }

    private fun classify(error: Exception): EmailDeliveryFailureCategory =
        when (error) {
            is MailAuthenticationException -> EmailDeliveryFailureCategory.AUTHENTICATION
            is MailException -> EmailDeliveryFailureCategory.TRANSPORT
            else -> EmailDeliveryFailureCategory.MESSAGE_BUILD
        }
}
