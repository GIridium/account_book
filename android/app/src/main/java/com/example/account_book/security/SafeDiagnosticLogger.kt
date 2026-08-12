package com.example.account_book.security

import android.util.Log
import java.util.UUID

internal enum class DiagnosticCategory {
    BUDGET_LOAD_FAILED,
    BUDGET_WRITE_FAILED,
    TRANSACTION_LOAD_FAILED,
    TRANSACTION_WRITE_FAILED,
    TRANSACTION_SYNC_FAILED,
    VIEW_MODEL_OPERATION_FAILED,
    SQLCIPHER_WRONG_KEY,
    SQLCIPHER_CORRUPT_CIPHERTEXT,
    SQLCIPHER_OPEN_FAILED,
    USER_DATABASE_OPEN_FAILED,
    USER_DATABASE_CLOSE_FAILED,
}

internal fun interface DiagnosticEventSink {
    fun write(event: String)
}

internal class DiagnosticLogger(
    private val sink: DiagnosticEventSink,
) {
    fun record(category: DiagnosticCategory): UUID {
        val diagnosticId = UUID.randomUUID()
        val event = "${category.name} diagnosticId=$diagnosticId"
        sink.write(event)
        return diagnosticId
    }
}

internal object SafeDiagnosticLogger {
    private const val TAG = "AccountBookSecurity"
    private val logger = DiagnosticLogger { event -> Log.e(TAG, event) }

    fun record(category: DiagnosticCategory): UUID = logger.record(category)

    internal fun forTest(sink: DiagnosticEventSink): DiagnosticLogger = DiagnosticLogger(sink)
}
