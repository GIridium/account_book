package com.example.account_book.ui

import com.example.account_book.data.user.UserSyncState
import com.example.account_book.domain.transaction.NewTransaction
import com.example.account_book.domain.transaction.Transaction
import com.example.account_book.domain.transaction.TransactionChange
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.util.UUID

/** UI completion timing only; persistence and identity checks remain in the current-user repositories. */
internal class TransactionFormSubmission(
    private val scope: CoroutineScope,
    private val isSubmitting: () -> Boolean,
    private val setSubmitting: (Boolean) -> Unit,
    private val persist: suspend (Transaction?, NewTransaction) -> Unit,
    private val reload: suspend () -> Unit,
    private val localWrite: () -> Unit,
    private val notice: (String?) -> Unit,
) {
    fun save(captured: Transaction?, value: NewTransaction, onSaved: () -> Unit) {
        if (isSubmitting()) return
        setSubmitting(true)
        notice(null)
        scope.launch {
            try {
                try {
                    persist(captured, value)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    notice("保存未完成，请重试")
                    return@launch
                }
                // A committed local write must never be offered as a failed create to retry.
                var message = "已保存到本机"
                try {
                    localWrite()
                    reload()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    message = "已保存到本机，列表刷新未完成，请下拉刷新"
                }
                coroutineContext.ensureActive()
                onSaved()
                notice(message)
            } finally {
                setSubmitting(false)
            }
        }
    }
}

internal suspend fun persistTransactionForm(
    captured: Transaction?,
    value: NewTransaction,
    create: suspend (NewTransaction) -> Transaction,
    find: suspend (UUID) -> Transaction?,
    update: suspend (UUID, Long, TransactionChange) -> Transaction,
) {
    if (captured == null) {
        create(value)
        return
    }
    val current = find(captured.localId)
    // Preserve the existing special case for confirmation of this exact pending create.
    val confirmedCreate = captured.remoteId == null && captured.serverVersion == 0L &&
        captured.syncState == UserSyncState.PENDING_CREATE && current != null &&
        current.remoteId != null && current.serverVersion == 1L && current.syncState == UserSyncState.SYNCED &&
        current.bookKey == captured.bookKey && current.clientTransactionId == captured.clientTransactionId &&
        current.amount == captured.amount && current.categoryCode == captured.categoryCode && current.type == captured.type &&
        current.remark == captured.remark && current.merchant == captured.merchant && current.occurredOn == captured.occurredOn
    update(
        captured.localId,
        if (confirmedCreate) 1L else captured.serverVersion,
        TransactionChange(value.bookKey, value.amount, value.categoryCode, value.type, value.remark, value.merchant, value.occurredOn),
    )
}
