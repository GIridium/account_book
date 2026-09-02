package com.example.account_book.ui.sync

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.account_book.di.PersonalBookRuntime
import com.example.account_book.sync.ConflictListItem
import com.example.account_book.sync.ConflictResolutionAction
import com.example.account_book.sync.ConflictResolutionResult
import com.example.account_book.sync.PersistentFailureListItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.UUID

internal class ConflictUiState(
    val items: List<ConflictListItem> = emptyList(),
    val failures: List<PersistentFailureListItem> = emptyList(),
    val selected: ConflictListItem? = null,
    val notice: String? = null,
    val submitting: Boolean = false,
) { override fun toString(): String = "ConflictUiState(redacted)" }

internal class ConflictViewModel(
    private val runtime: PersonalBookRuntime,
    private val onResolved: () -> Unit,
) : ViewModel() {
    private val mutable = MutableStateFlow(ConflictUiState())
    val state: StateFlow<ConflictUiState> = mutable.asStateFlow()

    fun load() = viewModelScope.launch {
        runCatching {
            runtime.sync.conflicts.listUnresolved() to runtime.sync.conflicts.listPersistentFailures()
        }
            .onSuccess { (conflicts, failures) ->
                mutable.value = ConflictUiState(conflicts, failures, mutable.value.selected)
            }
            .onFailure { mutable.value = ConflictUiState(notice = "数据更新问题暂时无法读取") }
    }

    fun select(item: ConflictListItem) {
        mutable.value = ConflictUiState(mutable.value.items, mutable.value.failures, item)
    }
    fun backToList() {
        mutable.value = ConflictUiState(mutable.value.items, mutable.value.failures)
    }

    fun resolve(id: UUID, action: ConflictResolutionAction) {
        if (mutable.value.submitting) return
        mutable.value = ConflictUiState(
            mutable.value.items,
            mutable.value.failures,
            mutable.value.selected,
            submitting = true,
        )
        viewModelScope.launch {
            val result = runtime.sync.conflicts.resolve(id, action)
            when (result) {
                ConflictResolutionResult.Completed -> {
                    runtime.sync.refreshPersistentState()
                    onResolved()
                    val remaining = runtime.sync.conflicts.listUnresolved()
                    val failures = runtime.sync.conflicts.listPersistentFailures()
                    mutable.value = ConflictUiState(remaining, failures, notice = "冲突已处理")
                }
                ConflictResolutionResult.Deferred -> mutable.value = ConflictUiState(
                    mutable.value.items, mutable.value.failures, notice = "冲突已保留",
                )
                ConflictResolutionResult.Offline -> mutable.value = ConflictUiState(
                    mutable.value.items, mutable.value.failures, mutable.value.selected, "需要联网后才能处理",
                )
                ConflictResolutionResult.ServerRecordUnavailable -> mutable.value = ConflictUiState(
                    mutable.value.items, mutable.value.failures, mutable.value.selected,
                    "服务器记录当前不可用，需要稍后重试",
                )
                ConflictResolutionResult.ReauthenticationRequired -> {
                    runtime.sync.requireReauthentication()
                    mutable.value = ConflictUiState(
                        mutable.value.items, mutable.value.failures, notice = "请重新登录",
                    )
                }
                ConflictResolutionResult.Failed -> mutable.value = ConflictUiState(
                    mutable.value.items, mutable.value.failures, mutable.value.selected,
                    "冲突处理失败，原修改已保留",
                )
            }
        }
    }

    class Factory(private val runtime: PersonalBookRuntime, private val onResolved: () -> Unit) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass == ConflictViewModel::class.java)
            return ConflictViewModel(runtime, onResolved) as T
        }
    }
}
