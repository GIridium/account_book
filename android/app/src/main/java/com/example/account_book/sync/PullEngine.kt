package com.example.account_book.sync

import com.example.account_book.data.user.CategoryType
import com.example.account_book.data.user.SyncEntityType
import com.example.account_book.data.user.UserDatabaseSchema
import com.example.account_book.di.UserSessionComponent
import com.example.account_book.network.api.BusinessApi
import kotlinx.coroutines.CancellationException
import retrofit2.Response
import java.io.IOException

internal fun interface PullTask {
    suspend fun run(): PullBatchResult

    companion object {
        val NONE = PullTask {
            PullBatchResult(PullEntityResult.Skipped, PullEntityResult.Skipped)
        }
    }
}

internal sealed interface PullEntityResult {
    class Completed(val summary: MergeSummary) : PullEntityResult {
        override fun toString(): String = "PullEntityResult.Completed(redacted)"
    }
    class Failed internal constructor(internal val safeCategory: String) : PullEntityResult {
        override fun toString(): String = "PullEntityResult.Failed(redacted)"
    }
    data object Skipped : PullEntityResult
}

internal class PullBatchResult(
    val transactions: PullEntityResult,
    val budgets: PullEntityResult,
) {
    override fun toString(): String = "PullBatchResult(redacted)"
}

internal class PullEngine(
    private val component: UserSessionComponent,
    private val businessApi: BusinessApi,
    private val validator: CompleteSnapshotValidator,
    private val merger: SnapshotMerger,
    private val currentAuthentication: () -> PullAuthenticationState?,
) {
    suspend fun pullCompleteSnapshots(): PullBatchResult {
        val transactions = guardedPull { pullTransactions() }
        val budgets = guardedPull { pullBudgets() }
        return PullBatchResult(transactions, budgets)
    }

    private suspend fun pullTransactions(): PullEntityResult {
        val request = requireRequest(SyncEntityType.TRANSACTION)
        val handle = component.databaseHandle()
        val categories = handle.database().categories().findAll().associate { it.code to it.type }
        val body = successfulBody(businessApi.getTransactions())
        val prepared = validator.validateTransactions(body, request, categories)
        requireCurrent(request, handle)
        val evidence = CompleteTransactionSnapshotEvidence(
            request = request,
            component = component,
            handle = handle,
            remoteTransactionIds = prepared.items.mapTo(linkedSetOf()) { it.remoteId },
        )
        return PullEntityResult.Completed(merger.mergeTransactions(TransactionSnapshotEnvelope(prepared, evidence)))
    }

    private suspend fun pullBudgets(): PullEntityResult {
        val request = requireRequest(SyncEntityType.BUDGET)
        val handle = component.databaseHandle()
        val categoryCodes = handle.database().categories().findAll().mapTo(linkedSetOf()) { it.code }
        val body = successfulBody(businessApi.getBudgets())
        val prepared = validator.validateBudgets(body, request, categoryCodes)
        requireCurrent(request, handle)
        val evidence = CompleteBudgetSnapshotEvidence(
            request = request,
            component = component,
            handle = handle,
            remoteBudgetCategoryCodes = prepared.items.mapTo(linkedSetOf()) { it.categoryCode },
        )
        return PullEntityResult.Completed(merger.mergeBudgets(BudgetSnapshotEnvelope(prepared, evidence)))
    }

    private suspend fun guardedPull(block: suspend () -> PullEntityResult): PullEntityResult = try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: SyncRefreshFailure) {
        PullEntityResult.Failed(failure.category)
    } catch (_: IOException) {
        PullEntityResult.Failed("TRANSPORT_FAILURE")
    } catch (_: Exception) {
        PullEntityResult.Failed("SNAPSHOT_REJECTED")
    }

    private fun requireRequest(entityType: SyncEntityType): SnapshotRequestIdentity {
        val current = requireNotNull(currentAuthentication()) { "AUTHENTICATED_IDENTITY_UNAVAILABLE" }
        check(component.ownerMatches(current.canonicalUserId)) { "SNAPSHOT_USER_MISMATCH" }
        return SnapshotRequestIdentity(
            canonicalUserId = current.canonicalUserId,
            recoveryGeneration = current.recoveryGeneration,
            entityType = entityType,
            bookKey = UserDatabaseSchema.PERSONAL_BOOK_KEY,
        )
    }

    private fun requireCurrent(request: SnapshotRequestIdentity, handle: com.example.account_book.data.user.UserDatabaseHandle) {
        val current = requireNotNull(currentAuthentication()) { "AUTHENTICATED_IDENTITY_UNAVAILABLE" }
        check(current.matches(request)) { "SNAPSHOT_AUTHENTICATION_CHANGED" }
        check(handle.isActive() && component.databaseHandle() === handle && handle.userId == request.canonicalUserId) {
            "SNAPSHOT_DATABASE_CHANGED"
        }
    }

    private fun <T> successfulBody(response: Response<List<T>>): List<T> {
        if (!response.isSuccessful) {
            response.errorBody()?.close()
            throw SyncRefreshFailure(when (response.code()) {
                401, 403 -> "AUTHENTICATION_REQUIRED"
                in 500..599 -> "SERVICE_FAILURE"
                else -> "SNAPSHOT_REJECTED"
            })
        }
        return requireNotNull(response.body()) { "SNAPSHOT_BODY_REQUIRED" }
    }

    override fun toString(): String = "PullEngine(redacted)"
}
