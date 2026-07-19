package com.example.app.service

import com.example.app.config.AuthProperties
import com.example.app.exception.EmailDeliveryException
import com.example.app.exception.EmailDeliveryFailureCategory
import jakarta.mail.AuthenticationFailedException
import jakarta.mail.MessagingException
import org.springframework.mail.MailAuthenticationException
import org.springframework.mail.MailException
import org.springframework.mail.MailSendException
import org.springframework.mail.javamail.JavaMailSender
import org.springframework.mail.javamail.MimeMessageHelper
import org.springframework.stereotype.Service
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.util.ArrayDeque
import java.util.Collections
import java.util.IdentityHashMap
import java.util.Locale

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
        val message = try {
            val message = mailSender.createMimeMessage()
            MimeMessageHelper(message, false, Charsets.UTF_8.name()).apply {
                setFrom(properties.mailFrom)
                setTo(email)
                setSubject(subject)
                setText(text, false)
            }
            message
        } catch (_: Exception) {
            throw EmailDeliveryException(EmailDeliveryFailureCategory.MESSAGE_BUILD)
        }

        try {
            mailSender.send(message)
        } catch (error: Exception) {
            throw EmailDeliveryException(classifySendFailure(error))
        }
    }

    private fun classifySendFailure(error: Throwable): EmailDeliveryFailureCategory {
        val graph = throwableGraph(error)
        return when {
            graph.any { it is MailAuthenticationException || it is AuthenticationFailedException } ->
                EmailDeliveryFailureCategory.AUTHENTICATION
            graph.any { it.hasMessageFragment(WRITE_TIMEOUT_MARKERS) } ->
                EmailDeliveryFailureCategory.WRITE_TIMEOUT
            graph.any {
                it is ConnectException || it.hasMessageFragment(CONNECTION_TIMEOUT_MARKERS)
            } -> EmailDeliveryFailureCategory.CONNECTION_TIMEOUT
            graph.any {
                it is SocketTimeoutException || it.hasMessageFragment(READ_TIMEOUT_MARKERS)
            } -> EmailDeliveryFailureCategory.READ_TIMEOUT
            graph.any { it is MailException || it is MessagingException } ->
                EmailDeliveryFailureCategory.TRANSPORT
            else -> EmailDeliveryFailureCategory.UNKNOWN
        }
    }

    private fun throwableGraph(root: Throwable): List<Throwable> {
        val visited = Collections.newSetFromMap(IdentityHashMap<Throwable, Boolean>())
        val pending = ArrayDeque<Throwable>()
        pending.add(root)

        while (pending.isNotEmpty() && visited.size < MAX_THROWABLE_GRAPH_NODES) {
            val current = pending.removeFirst()
            if (!visited.add(current)) continue

            current.cause?.let(pending::addLast)
            if (current is MessagingException) {
                current.nextException?.let(pending::addLast)
            }
            if (current is MailSendException) {
                current.failedMessages.values.forEach(pending::addLast)
            }
        }
        return visited.toList()
    }

    private fun Throwable.hasMessageFragment(markers: Set<String>): Boolean {
        val transientMessage = message?.lowercase(Locale.ROOT) ?: return false
        return markers.any(transientMessage::contains)
    }

    private companion object {
        const val MAX_THROWABLE_GRAPH_NODES = 64
        val WRITE_TIMEOUT_MARKERS = setOf(
            "write timeout",
            "write timed out",
            "timed out while writing",
        )
        val CONNECTION_TIMEOUT_MARKERS = setOf(
            "connect timeout",
            "connect timed out",
            "connection timeout",
            "connection timed out",
        )
        val READ_TIMEOUT_MARKERS = setOf(
            "read timeout",
            "read timed out",
            "timed out while reading",
        )
    }
}
