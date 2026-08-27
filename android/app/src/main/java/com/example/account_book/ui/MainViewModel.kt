package com.example.account_book.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.account_book.data.user.CategoryRefreshState
import com.example.account_book.di.PersonalBookRuntime
import com.example.account_book.domain.budget.BudgetChange
import com.example.account_book.domain.budget.BudgetDraft
import com.example.account_book.domain.transaction.NewTransaction
import com.example.account_book.domain.transaction.TransactionChange
import com.example.account_book.ui.business.BusinessUiState
import com.example.account_book.sync.SyncTrigger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal class MainViewModel(private val runtime: PersonalBookRuntime) : ViewModel() {
    private val mutable = MutableStateFlow(BusinessUiState())
    val state: StateFlow<BusinessUiState> = mutable.asStateFlow()
    val syncState = runtime.sync.state
    val syncEvents = runtime.sync.events
    fun start() = submit { val catalog = runtime.categories.refresh(); reload(catalog.state, if (catalog.state == CategoryRefreshState.STALE) "分类暂时无法更新" else null) }
    fun retryCategories() = start()
    fun refreshAfterConflict() = submit { reload(state.value.categoryState, null) }
    fun addTransaction(value: NewTransaction) = submit { runtime.transactions.create(value); localWrite(); reload(state.value.categoryState, "已保存，待同步") }
    fun updateTransaction(id: java.util.UUID, version: Long, value: NewTransaction) = submit {
        runtime.transactions.update(id, version, TransactionChange(value.bookKey, value.amount, value.categoryCode, value.type, value.remark, value.merchant, value.occurredOn))
        localWrite()
        reload(state.value.categoryState, "已保存，待同步")
    }
    fun deleteTransaction(id: java.util.UUID, version: Long) = submit { runtime.transactions.delete(id, version); localWrite(); reload(state.value.categoryState, "已删除，待同步") }
    fun saveBudget(categoryCode: String, cents: Long, version: Long?) = submit {
        if (version == null) runtime.budgets.create(BudgetDraft(categoryCode = categoryCode, limitCents = cents))
        else runtime.budgets.update(version, BudgetChange(categoryCode = categoryCode, limitCents = cents))
        localWrite()
        reload(state.value.categoryState, "已保存，待同步")
    }
    fun deleteBudget(categoryCode: String, version: Long) = submit { runtime.budgets.delete(categoryCode, version); localWrite(); reload(state.value.categoryState, "已删除，待同步") }
    private fun localWrite() = runtime.sync.request(SyncTrigger.LOCAL_WRITE)
    private suspend fun reload(categoryState: CategoryRefreshState, notice: String?) { mutable.value = BusinessUiState(runtime.transactions.list(), runtime.budgets.list(), runtime.categories.allForDisplay(), categoryState, notice, false) }
    private fun submit(block: suspend () -> Unit) {
        if (mutable.value.submitting) return
        mutable.value = copy(submitting = true, notice = null)
        viewModelScope.launch { try { block() } catch (_: Exception) { mutable.value = copy(submitting = false, notice = "操作未完成，请重试") } }
    }
    private fun copy(submitting: Boolean = mutable.value.submitting, notice: String? = mutable.value.notice) = BusinessUiState(mutable.value.transactions, mutable.value.budgets, mutable.value.categories, mutable.value.categoryState, notice, submitting)
    class Factory(private val runtime: PersonalBookRuntime) : ViewModelProvider.Factory { @Suppress("UNCHECKED_CAST") override fun <T : ViewModel> create(modelClass: Class<T>): T { require(modelClass == MainViewModel::class.java); return MainViewModel(runtime) as T } }
}
