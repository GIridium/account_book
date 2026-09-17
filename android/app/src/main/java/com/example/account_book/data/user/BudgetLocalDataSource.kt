package com.example.account_book.data.user

import androidx.room.withTransaction
import com.example.account_book.data.user.entity.BudgetEntity
import com.example.account_book.domain.budget.BudgetChange
import com.example.account_book.domain.budget.BudgetDraft
import com.example.account_book.sync.NormalizedBudgetTarget
import com.example.account_book.sync.OutboxWriter
import com.example.account_book.sync.OutboxDeleteResult
import java.util.UUID

internal interface BudgetWriteObserver { fun afterEntityWrite() = Unit; fun afterOutboxWrite() = Unit
    companion object { val NONE = object : BudgetWriteObserver {} } }

internal class BudgetLocalDataSource(private val uuidFactory: () -> UUID, private val observer: BudgetWriteObserver) {
    suspend fun create(db: UserDatabase, draft: BudgetDraft): BudgetEntity = db.withTransaction {
        validate(db, draft.bookKey, draft.categoryCode)
        check(db.categories().findByCode(draft.categoryCode)?.type == CategoryType.EXPENSE) { "EXPENSE_BUDGET_REQUIRED" }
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
        val outbox = OutboxWriter(db.syncOperations())
        val operation = outbox.updateBudget(change.bookKey, change.categoryCode, current.syncState, NormalizedBudgetTarget.state(change.bookKey, change.categoryCode, change.limitCents), expectedVersion, uuidFactory)
        observer.afterOutboxWrite()
        val updated = current.copy(limitCents = change.limitCents, lastMutationId = operation.mutationId, syncState = if (current.syncState == UserSyncState.PENDING_CREATE) UserSyncState.PENDING_CREATE else UserSyncState.PENDING_UPDATE)
        check(db.budgets().update(updated) == 1); observer.afterEntityWrite(); updated
    }

    suspend fun delete(db: UserDatabase, bookKey: String, categoryCode: String, expectedVersion: Long) = db.withTransaction {
        validateBook(bookKey)
        val current = db.budgets().find(bookKey, categoryCode) ?: throw IllegalStateException("BUDGET_NOT_FOUND")
        check(current.serverVersion == expectedVersion && current.syncState != UserSyncState.PENDING_DELETE) { "BUDGET_VERSION_MISMATCH" }
        val outbox = OutboxWriter(db.syncOperations())
        val confirmed = current.serverVersion > 0L
        val result = outbox.deleteBudget(bookKey, categoryCode, current.syncState, uuidFactory, NormalizedBudgetTarget.delete(bookKey, categoryCode, confirmed), expectedVersion, confirmed)
        observer.afterOutboxWrite()
        if (result == OutboxDeleteResult.CollapseLocalCreate) { check(db.budgets().delete(bookKey, categoryCode) == 1); observer.afterEntityWrite(); return@withTransaction }
        val deleteOperation = (result as OutboxDeleteResult.Operation).operation
        check(db.budgets().update(current.copy(lastMutationId = deleteOperation.mutationId, syncState = UserSyncState.PENDING_DELETE)) == 1); observer.afterEntityWrite()
    }

    private suspend fun validate(db: UserDatabase, bookKey: String, code: String) { validateBook(bookKey); val category = db.categories().findByCode(code) ?: error("CATEGORY_NOT_FOUND"); check(category.isActive) { "CATEGORY_INACTIVE" } }
    private fun validateBook(bookKey: String) { check(bookKey == UserDatabaseSchema.PERSONAL_BOOK_KEY) { "PERSONAL_BOOK_REQUIRED" } }
}
