package com.example.account_book.sync

import com.example.account_book.data.user.SyncEntityType
import com.example.account_book.data.user.UserDatabaseHandle
import com.example.account_book.di.UserSessionComponent

internal class CompleteSnapshotEvidence internal constructor(
    val request: SnapshotRequestIdentity,
    val component: UserSessionComponent,
    val handle: UserDatabaseHandle,
    remoteTransactionIds: Set<Long>,
) {
    private val remoteTransactionIds = remoteTransactionIds.toSet()

    init {
        check(component.ownerMatches(request.canonicalUserId)) { "SNAPSHOT_COMPONENT_OWNER_MISMATCH" }
        check(handle.userId == request.canonicalUserId && handle.isActive()) { "SNAPSHOT_DATABASE_OWNER_MISMATCH" }
        check(component.databaseHandle() === handle) { "SNAPSHOT_DATABASE_HANDLE_MISMATCH" }
        if (request.entityType == SyncEntityType.BUDGET) {
            check(remoteTransactionIds.isEmpty()) { "SNAPSHOT_EVIDENCE_TYPE_MISMATCH" }
        }
    }

    fun provesTransactionMissing(remoteId: Long): Boolean =
        request.entityType == SyncEntityType.TRANSACTION && remoteId > 0L && remoteId !in remoteTransactionIds

    override fun toString(): String = "CompleteSnapshotEvidence(redacted)"
}
