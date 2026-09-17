package com.example.account_book.ui.sync

internal sealed interface SyncUiState {
    data object Idle : SyncUiState
    data object Offline : SyncUiState
    data object Syncing : SyncUiState
    data object Success : SyncUiState
    class PartialFailure(val hasPersistentIssue: Boolean) : SyncUiState {
        override fun toString(): String = "SyncUiState.PartialFailure(redacted)"
    }
    class Failed(val hasPersistentIssue: Boolean) : SyncUiState {
        override fun toString(): String = "SyncUiState.Failed(redacted)"
    }
    class Conflict(val count: Int) : SyncUiState {
        init { require(count > 0) { "INVALID_CONFLICT_COUNT" } }
        override fun toString(): String = "SyncUiState.Conflict(redacted)"
    }
    data object ReauthenticationRequired : SyncUiState
}

internal sealed interface SyncUiEvent {
    class Completed internal constructor(internal val sequence: Long) : SyncUiEvent {
        override fun toString(): String = "SyncUiEvent.Completed(redacted)"
    }
}

internal class PersistentSyncSummary(
    val unresolvedConflicts: Int,
    val retryableOrPermanentFailures: Int,
) {
    init {
        require(unresolvedConflicts >= 0 && retryableOrPermanentFailures >= 0) { "INVALID_SYNC_SUMMARY" }
    }
    override fun toString(): String = "PersistentSyncSummary(redacted)"
}
