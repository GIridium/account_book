package com.example.account_book.data.user

enum class UserSyncState {
    LOCAL_ONLY,
    PENDING_CREATE,
    PENDING_UPDATE,
    PENDING_DELETE,
    SYNCED,
    CONFLICT,
}

enum class BookType {
    PERSONAL,
    SHARED,
}

enum class CategoryType {
    INCOME,
    EXPENSE,
}

enum class SyncEntityType {
    TRANSACTION,
    BUDGET,
}

enum class SyncOperationType {
    CREATE,
    UPDATE,
    DELETE,
}

enum class SyncAttemptState {
    NEVER_ATTEMPTED,
    MAY_HAVE_BEEN_SENT,
}

enum class SyncOperationStatus {
    PENDING,
    RETRYABLE_FAILURE,
    BLOCKED_CONFLICT,
    PERMANENT_FAILURE,
}

enum class ConflictType {
    VERSION_CONFLICT,
    REMOTE_DELETED,
}

enum class ConflictResolutionStatus {
    UNRESOLVED,
    RESOLVED_KEEP_LOCAL,
    RESOLVED_ACCEPT_REMOTE,
}
