package com.example.account_book.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class SafeDiagnosticLoggerTest {
    @Test
    fun recordEmitsOnlyFixedCategoryAndRandomDiagnosticId() {
        val events = mutableListOf<String>()
        val logger = SafeDiagnosticLogger.forTest(events::add)

        val first = logger.record(DiagnosticCategory.BUDGET_LOAD_FAILED)
        val second = logger.record(DiagnosticCategory.BUDGET_LOAD_FAILED)

        assertNotEquals(first, second)
        assertEquals(
            listOf(
                "BUDGET_LOAD_FAILED diagnosticId=$first",
                "BUDGET_LOAD_FAILED diagnosticId=$second",
            ),
            events,
        )
        events.forEach { event ->
            val id = requireNotNull(EVENT_PATTERN.matchEntire(event)).groupValues[2]
            UUID.fromString(id)
        }
    }

    @Test
    fun failureCanariesNeverReachDiagnosticEvent() {
        val events = mutableListOf<String>()
        val logger = SafeDiagnosticLogger.forTest(events::add)
        val secret = "task10-secret-${UUID.randomUUID()}"
        val entityId = "entity-${UUID.randomUUID()}"
        val fullPath = "C:\\private\\account_book_test_${UUID.randomUUID()}.db"

        try {
            throw IllegalStateException("$secret $entityId $fullPath")
        } catch (_: IllegalStateException) {
            logger.record(DiagnosticCategory.TRANSACTION_WRITE_FAILED)
        }

        assertEquals(1, events.size)
        val event = events.single()
        assertTrue(EVENT_PATTERN.matches(event))
        assertFalse(event.contains(secret))
        assertFalse(event.contains(entityId))
        assertFalse(event.contains(fullPath))
    }

    @Test
    fun publicLoggingSurfaceAcceptsOnlyCategory() {
        val record = DiagnosticLogger::class.java.declaredMethods.single { it.name == "record" }

        assertEquals(listOf(DiagnosticCategory::class.java), record.parameterTypes.toList())
        assertFalse(DiagnosticLogger::class.java.declaredFields.any { field ->
            Throwable::class.java.isAssignableFrom(field.type)
        })
    }

    companion object {
        private val EVENT_PATTERN = Regex(
            "^([A-Z][A-Z0-9_]+) diagnosticId=([0-9a-f]{8}-[0-9a-f]{4}-[1-5][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12})$",
        )
    }
}
