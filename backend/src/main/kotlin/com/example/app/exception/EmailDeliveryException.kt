package com.example.app.exception

enum class EmailDeliveryFailureCategory {
    CONNECTION_TIMEOUT,
    READ_TIMEOUT,
    WRITE_TIMEOUT,
    AUTHENTICATION,
    TRANSPORT,
    MESSAGE_BUILD,
    UNKNOWN,
}

class EmailDeliveryException(
    val category: EmailDeliveryFailureCategory,
    cause: Throwable? = null,
) : RuntimeException("Email delivery failed", cause)
