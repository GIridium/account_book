package com.example.account_book.data.user

import androidx.room.withTransaction
import com.example.account_book.data.user.entity.BudgetEntity
import com.example.account_book.domain.budget.BudgetChange
import com.example.account_book.domain.budget.BudgetDraft
import com.example.account_book.sync.NormalizedBudgetTarget
import com.example.account_book.sync.OutboxWriter
import java.util.UUID

internal interface BudgetWriteObserver { fun afterEntityWrite() = Unit; fun afterOutboxWrite() = Unit
    companion object { val NONE = object : BudgetWriteObserver {} } }

internal class BudgetLocalDataSource(private val uuidFactory: () -> UUID, private val observer: BudgetWriteObserver) {
    suspend fun create(db: UserDatabase, draft: BudgetDraft): BudgetEntity = db.withTransaction {
        validate(db, draft.bookKey, draft.categoryCode)
        check(db.budgets().find(draft.bookKey, draft.categoryCode) == null) { "BUDGET_ALREADY_EXISTS" }
        val operationId = uuidFactory(); val mutationId = uuidFactory()
        val entity = BudgetEntity(draft.bookKey, draft.categoryCode, draft.limitCents, 0L, 0L, mutationId, UserSyncState.PENDING_CREATE)
        db.budgets().insert(entity); observer.afterEntityWrite()
        OutboxWriter(db.syncOperations()).appendBudget(draft.bookKey, draft.categoryCode, SyncOperationType.CREATE, operationId, mutationId, NormalizedBudgetTarget.state(draft.bookKey, draft.categoryCode, draft.limitCents), 0L)
        observer.afterOutboxWrite(); entity
    }

    suspend fun update(db: UserDatabase, expectedVersion: Long, change: BudgetChange): BudgetEntity = db.withTransaction {
        validate(db, change.bookKey, change.categoryCode)
        val current = db.budgets().find(change.bookKey, change.categoryCode) ?: throw IllegalStateException("BUDGET_NOT_FOUND")
        check(current.serverVersion == expectedVersion && current.syncState != UserSyncState.PENDING_DELETE) { "BUDGET_VERSION_MISMATCH" }
        val ops = db.syncOperations().findForEntity(SyncEntityType.BUDGET, key(change.bookKey, change.categoryCode), change.bookKey)
        val merge = ops.lastOrNull()?.takeIf { it.attemptState == SyncAttemptState.NEVER_ATTEMPTED && ((current.syncState == UserSyncState.PENDING_CREATE && it.operationType == SyncOperationType.CREATE) || (current.syncState == UserSyncState.PENDING_UPDATE && it.operationType == SyncOperationType.UPDATE)) }
        val operationId = merge?.operationId ?: uuidFactory(); val mutationId = merge?.mutationId ?: uuidFactory()
        val updated = current.copy(limitCents = change.limitCents, lastMutationId = mutationId, syncState = if (current.syncState == UserSyncState.PENDING_CREATE) UserSyncState.PENDING_CREATE else UserSyncState.PENDING_UPDATE)
        check(db.budgets().update(updated) == 1); observer.afterEntityWrite()
        val outbox = OutboxWriter(db.syncOperations()); val target = NormalizedBudgetTarget.state(change.bookKey, change.categoryCode, change.limitCents)
        if (merge != null) outbox.replaceTarget(merge, target) else outbox.appendBudget(change.bookKey, change.categoryCode, SyncOperationType.UPDATE, operationId, mutationId, target, expectedVersion)
        observer.afterOutboxWrite(); updated
    }

    suspend fun delete(db: UserDatabase, bookKey: String, categoryCode: String, expectedVersion: Long) = db.withTransaction {
        validateBook(bookKey)
        val current = db.budgets().find(bookKey, categoryCode) ?: throw IllegalStateException("BUDGET_NOT_FOUND")
        check(current.serverVersion == expectedVersion && current.syncState != UserSyncState.PENDING_DELETE) { "BUDGET_VERSION_MISMATCH" }
        val ops = db.syncOperations().findForEntity(SyncEntityType.BUDGET, key(bookKey, categoryCode), bookKey)
        val collapse = ops.singleOrNull()?.takeIf { current.serverVersion == 0L && current.syncState == UserSyncState.PENDING_CREATE && it.operationType == SyncOperationType.CREATE && it.attemptState == SyncAttemptState.NEVER_ATTEMPTED }
        val outbox = OutboxWriter(db.syncOperations())
        if (collapse != null) { outbox.delete(collapse); observer.afterOutboxWrite(); check(db.budgets().delete(bookKey, categoryCode) == 1); observer.afterEntityWrite(); return@withTransaction }
        val operationId = uuidFactory(); val mutationId = uuidFactory(); val confirmed = current.serverVersion > 0L
        outbox.appendBudget(bookKey, categoryCode, SyncOperationType.DELETE, operationId, mutationId, NormalizedBudgetTarget.delete(bookKey, categoryCode, confirmed), expectedVersion, confirmed)
        observer.afterOutboxWrite(); check(db.budgets().update(current.copy(lastMutationId = mutationId, syncState = UserSyncState.PENDING_DELETE)) == 1); observer.afterEntityWrite()
    }

    private suspend fun validate(db: UserDatabase, bookKey: String, code: String) { validateBook(bookKey); val category = db.categories().findByCode(code) ?: error("CATEGORY_NOT_FOUND"); check(category.isActive) { "CATEGORY_INACTIVE" } }
    private fun validateBook(bookKey: String) { check(bookKey == UserDatabaseSchema.PERSONAL_BOOK_KEY) { "PERSONAL_BOOK_REQUIRED" } }
    private fun key(bookKey: String, code: String) = "$bookKey|$code"
}
