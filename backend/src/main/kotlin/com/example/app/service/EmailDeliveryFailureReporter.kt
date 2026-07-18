package com.example.app.service

import com.example.app.exception.EmailDeliveryException
import com.example.app.exception.EmailDeliveryFailureCategory
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.util.UUID

enum class EmailDeliveryAction {
    REGISTRATION_VERIFICATION,
    VERIFICATION_RESEND,
    PASSWORD_RESET,
}

@Component
class EmailDeliveryFailureReporter {
    private val logger = LoggerFactory.getLogger(javaClass)

    fun report(action: EmailDeliveryAction, error: Throwable) {
        val category = (error as? EmailDeliveryException)?.category
            ?: EmailDeliveryFailureCategory.UNKNOWN
        logger.warn(
            "Email delivery failed eventId={} action={} category={}",
            UUID.randomUUID(),
            action,
            category,
        )
    }
}
