package com.example.account_book.sync

internal enum class SyncTrigger {
    AUTHENTICATED,
    FOREGROUND,
    NETWORK_RECOVERED,
    LOCAL_WRITE,
    MANUAL_REFRESH,
}

internal class PushBatchResult(
    val completed: Int,
    val conflicts: Int,
    val retryableFailures: Int,
    val permanentFailures: Int,
    val failureCategories: Set<String> = emptySet(),
    val categoryState: com.example.account_book.data.user.CategoryRefreshState? = null,
) {
    init {
        require(completed >= 0 && conflicts >= 0 && retryableFailures >= 0 && permanentFailures >= 0) {
            "INVALID_PUSH_COUNTS"
        }
    }

    override fun toString(): String = "PushBatchResult(redacted)"
}

internal sealed interface PushAttemptResult {
    data object Completed : PushAttemptResult
    class Retryable internal constructor(internal val safeCategory: String) : PushAttemptResult {
        override fun toString(): String = "PushAttemptResult.Retryable(redacted)"
    }
    data object Conflict : PushAttemptResult
    class PermanentFailure internal constructor(internal val safeCategory: String) : PushAttemptResult {
        override fun toString(): String = "PushAttemptResult.PermanentFailure(redacted)"
    }
}
