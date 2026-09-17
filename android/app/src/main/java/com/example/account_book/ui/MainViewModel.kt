package com.example.account_book.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.account_book.data.user.CategoryRefreshState
import com.example.account_book.data.user.UserSyncState
import com.example.account_book.di.PersonalBookRuntime
import com.example.account_book.domain.budget.BudgetChange
import com.example.account_book.domain.budget.BudgetDraft
import com.example.account_book.domain.transaction.NewTransaction
import com.example.account_book.domain.transaction.Transaction
import com.example.account_book.domain.transaction.TransactionChange
import com.example.account_book.ui.business.BusinessUiState
import com.example.account_book.sync.SyncTrigger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class MainViewModel(private val runtime: PersonalBookRuntime) : ViewModel() {
    private val mutable = MutableStateFlow(BusinessUiState())
    private val operationMutex = Mutex()
    val state: StateFlow<BusinessUiState> = mutable.asStateFlow()
    val syncState = runtime.sync.state
    val syncEvents = runtime.sync.events
    private val mutableRefreshing = MutableStateFlow(false)
    val refreshing = mutableRefreshing.asStateFlow()
    private val mutableRefreshNotice = MutableStateFlow<String?>(null)
    val refreshNotice = mutableRefreshNotice.asStateFlow()
    fun clearRefreshNotice() { mutableRefreshNotice.value = null }
    fun refresh(onAccountRefresh: suspend () -> Unit = {}) {
        if (mutableRefreshing.value) return
        mutableRefreshing.value = true
        mutableRefreshNotice.value = null
        viewModelScope.launch {
            try {
                val (categoryState, message) = kotlinx.coroutines.coroutineScope {
                    val account = launch { onAccountRefresh() }
                    val result = runtime.sync.refresh()
                    account.join()
                    result
                }
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                operationMutex.withLock {
                    val current = mutable.value
                    reload(categoryState ?: current.categoryState, current.notice.withoutCategoryWarning(), current.submitting)
                }
                mutableRefreshNotice.value = message
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                mutableRefreshNotice.value = "刷新未完成，请稍后重试。"
            } finally {
                mutableRefreshing.value = false
            }
        }
    }
    fun start() = submit(clearNotice = false) {
        val catalog = runtime.categories.refresh()
        reload(catalog.state, state.value.notice.withoutCategoryWarning())
    }
    private fun String?.withoutCategoryWarning(): String? = takeUnless { it == "分类暂时无法更新" }
    fun retryCategories() = start()
    fun refreshAfterConflict() = submit { reload(state.value.categoryState, null) }
    fun reloadFromCurrentUserRoom() {
        viewModelScope.launch {
            try {
                operationMutex.withLock {
                    val current = mutable.value
                    reload(current.categoryState, current.notice.withoutCategoryWarning(), current.submitting)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                mutable.value = copy(notice = "操作未完成，请重试")
            }
        }
    }
    fun addTransaction(value: NewTransaction) = submit { runtime.transactions.create(value); localWrite(); reload(state.value.categoryState, "保存成功") }
    fun updateTransaction(captured: Transaction, value: NewTransaction) = submit {
        runtime.transactions.update(
            captured.localId,
            expectedVersionForCapturedCreateConfirmation(captured),
            TransactionChange(value.bookKey, value.amount, value.categoryCode, value.type, value.remark, value.merchant, value.occurredOn),
        )
        localWrite()
        reload(state.value.categoryState, "保存成功")
    }
    fun deleteTransaction(id: java.util.UUID, version: Long) = submit { runtime.transactions.delete(id, version); localWrite(); reload(state.value.categoryState, "已删除") }
    fun saveBudget(categoryCode: String, cents: Long, version: Long?) = submit {
        if (version == null) runtime.budgets.create(BudgetDraft(categoryCode = categoryCode, limitCents = cents))
        else runtime.budgets.update(version, BudgetChange(categoryCode = categoryCode, limitCents = cents))
        localWrite()
        reload(state.value.categoryState, "保存成功")
    }
    fun deleteBudget(categoryCode: String, version: Long) = submit { runtime.budgets.delete(categoryCode, version); localWrite(); reload(state.value.categoryState, "已删除") }
    private fun localWrite() = runtime.sync.request(SyncTrigger.LOCAL_WRITE)
    private suspend fun reload(categoryState: CategoryRefreshState, notice: String?, submitting: Boolean = false) {
        val month = runtime.budgets.currentMonth()
        mutable.value = BusinessUiState(runtime.transactions.list(), runtime.budgets.list(month = month), runtime.categories.allForDisplay(), categoryState, notice, submitting, month)
    }
    fun refreshBudgetMonth() {
        if (state.value.budgetMonth != runtime.budgets.currentMonth()) reloadFromCurrentUserRoom()
    }
    private suspend fun expectedVersionForCapturedCreateConfirmation(captured: Transaction): Long {
        val current = runtime.transactions.find(captured.localId) ?: return captured.serverVersion
        return if (
            captured.remoteId == null &&
            captured.serverVersion == 0L &&
            captured.syncState == UserSyncState.PENDING_CREATE &&
            current.remoteId != null &&
            current.serverVersion == 1L &&
            current.syncState == UserSyncState.SYNCED &&
            current.sameBusinessContentAs(captured)
        ) {
            current.serverVersion
        } else {
            captured.serverVersion
        }
    }
    private fun Transaction.sameBusinessContentAs(other: Transaction): Boolean =
        bookKey == other.bookKey && clientTransactionId == other.clientTransactionId && amount == other.amount &&
            categoryCode == other.categoryCode && type == other.type && remark == other.remark && merchant == other.merchant &&
            occurredOn == other.occurredOn
    private fun submit(clearNotice: Boolean = true, block: suspend () -> Unit) {
        if (mutable.value.submitting) return
        mutable.value = copy(submitting = true, notice = if (clearNotice) null else mutable.value.notice)
        viewModelScope.launch {
            try {
                operationMutex.withLock { block() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                mutable.value = copy(submitting = false, notice = "操作未完成，请重试")
            }
        }
    }
    private fun copy(submitting: Boolean = mutable.value.submitting, notice: String? = mutable.value.notice) = BusinessUiState(mutable.value.transactions, mutable.value.budgets, mutable.value.categories, mutable.value.categoryState, notice, submitting, mutable.value.budgetMonth)
    class Factory(private val runtime: PersonalBookRuntime) : ViewModelProvider.Factory { @Suppress("UNCHECKED_CAST") override fun <T : ViewModel> create(modelClass: Class<T>): T { require(modelClass == MainViewModel::class.java); return MainViewModel(runtime) as T } }
}
