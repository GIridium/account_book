package com.example.account_book.ui.sync

import com.example.account_book.data.user.UserSyncState
import org.junit.Assert.assertEquals
import org.junit.Test

class SyncPresentationPolicyTest {
    @Test
    fun normalAndQueuedStatesStayQuietWhileDeleteAndConflictAreSpecial() {
        listOf(
            UserSyncState.SYNCED,
            UserSyncState.LOCAL_ONLY,
            UserSyncState.PENDING_CREATE,
            UserSyncState.PENDING_UPDATE,
        ).forEach { state ->
            assertEquals(EntrySyncPresentation.QUIET, SyncPresentationPolicy.entry(state))
        }
        assertEquals(EntrySyncPresentation.OMIT, SyncPresentationPolicy.entry(UserSyncState.PENDING_DELETE))
        assertEquals(EntrySyncPresentation.NEEDS_ACTION, SyncPresentationPolicy.entry(UserSyncState.CONFLICT))
    }
}
