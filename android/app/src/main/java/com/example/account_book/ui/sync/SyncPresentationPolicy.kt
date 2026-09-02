package com.example.account_book.ui.sync

import com.example.account_book.data.user.UserSyncState

internal enum class EntrySyncPresentation { QUIET, OMIT, NEEDS_ACTION }

internal object SyncPresentationPolicy {
    fun entry(state: UserSyncState): EntrySyncPresentation = when (state) {
        UserSyncState.PENDING_DELETE -> EntrySyncPresentation.OMIT
        UserSyncState.CONFLICT -> EntrySyncPresentation.NEEDS_ACTION
        UserSyncState.SYNCED,
        UserSyncState.LOCAL_ONLY,
        UserSyncState.PENDING_CREATE,
        UserSyncState.PENDING_UPDATE,
        -> EntrySyncPresentation.QUIET
    }
}
