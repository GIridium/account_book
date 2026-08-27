package com.example.account_book.auth

import com.example.account_book.network.api.ProtectedAuthApi
import com.example.account_book.security.RefreshCredentialStore
import com.example.account_book.di.UserSessionComponent
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class AccountSessionBinding internal constructor(
    internal val canonicalUserId: String,
    internal val generation: Long,
    internal val component: UserSessionComponent,
) {
    override fun toString(): String = "AccountSessionBinding(redacted)"
}

internal class LocalAccountRisk(
    val pendingOperations: Int,
    val persistentFailures: Int,
    val unresolvedConflicts: Int,
    val known: Boolean,
) {
    val hasUnsyncedData: Boolean
        get() = !known || pendingOperations > 0 || persistentFailures > 0 || unresolvedConflicts > 0

    override fun equals(other: Any?): Boolean = other is LocalAccountRisk &&
        pendingOperations == other.pendingOperations &&
        persistentFailures == other.persistentFailures &&
        unresolvedConflicts == other.unresolvedConflicts &&
        known == other.known

    override fun hashCode(): Int = arrayOf(pendingOperations, persistentFailures, unresolvedConflicts, known).contentHashCode()

    override fun toString(): String = "LocalAccountRisk(redacted)"

    companion object {
        val UNKNOWN = LocalAccountRisk(0, 0, 0, false)
    }
}

internal enum class LocalExitTarget {
    LOCKED_OFFLINE,
    SIGNED_OUT,
}

internal class LocalDataDeletionConfirmation internal constructor(
    internal val binding: AccountSessionBinding,
    internal val risk: LocalAccountRisk,
) {
    override fun toString(): String = "LocalDataDeletionConfirmation(redacted)"
}

internal sealed interface AccountActionResult {
    val notice: String?

    class CurrentDeviceSignedOut internal constructor(val serverRevocationConfirmed: Boolean) : AccountActionResult {
        override val notice: String? = if (serverRevocationConfirmed) null else CURRENT_DEVICE_UNKNOWN
        override fun toString(): String = "CurrentDeviceSignedOut(redacted)"
    }

    data object AllDevicesSignedOut : AccountActionResult { override val notice: String? = null }
    data object Locked : AccountActionResult { override val notice: String? = UNSYNCED_RETAINED }
    data object LocalOnlySignedOut : AccountActionResult { override val notice: String? = LOCAL_ONLY_NOTICE }
    data object Cancelled : AccountActionResult { override val notice: String? = null }
    data object OfflineRejected : AccountActionResult { override val notice: String? = ONLINE_REQUIRED }
    data object RemoteRejected : AccountActionResult { override val notice: String? = OPERATION_NOT_COMPLETED }
    data object SessionChanged : AccountActionResult { override val notice: String? = OPERATION_NOT_COMPLETED }
    data object DeletionCompleted : AccountActionResult { override val notice: String? = LOCAL_DATA_DELETED }
    data object DeletionFailed : AccountActionResult { override val notice: String? = LOCAL_DATA_DELETE_FAILED }

    class DeletionPrepared internal constructor(
        val confirmation: LocalDataDeletionConfirmation,
        val risk: LocalAccountRisk,
    ) : AccountActionResult {
        override val notice: String? = null
        override fun toString(): String = "DeletionPrepared(redacted)"
    }

    companion object {
        const val CURRENT_DEVICE_UNKNOWN = "已从本机退出，但服务端会话是否撤销暂时无法确认。"
        const val LOCAL_ONLY_NOTICE = "已仅从本机退出；服务端 Session 尚未撤销。待同步数据会保留，只有同一账号以后重新登录才能恢复同步。"
        const val UNSYNCED_RETAINED = "本机待同步数据和冲突已保留，重新验证同一账号后可继续处理。"
        const val ONLINE_REQUIRED = "此操作需要联网。"
        const val OPERATION_NOT_COMPLETED = "操作未完成，本机登录状态未改变。"
        const val LOCAL_DATA_DELETED = "仅删除了本机缓存；服务端数据和账号没有删除。"
        const val LOCAL_DATA_DELETE_FAILED = "本机数据未能安全删除，请稍后重试。"
    }
}

internal class LogoutCoordinator(
    private val protectedAuthApi: ProtectedAuthApi,
    private val credentialStore: RefreshCredentialStore,
    private val authCoordinator: AuthCoordinator,
    private val connectivity: ConnectivityObserver,
    private val rebootstrap: suspend () -> Unit,
    private val onLocalSessionClosed: () -> Unit = {},
) {
    private val mutex = Mutex()

    fun isOnline(): Boolean = connectivity.isOnline()

    suspend fun inspectCurrentRisk(): LocalAccountRisk = mutex.withLock {
        runCatching {
            authCoordinator.inspectAccountRisk(authCoordinator.captureAccountBinding())
        }.getOrElse { LocalAccountRisk.UNKNOWN }
    }

    suspend fun logoutCurrentDevice(): AccountActionResult = mutex.withLock {
        val binding = runCatching { authCoordinator.captureAccountBinding() }.getOrNull()
            ?: return@withLock AccountActionResult.SessionChanged
        val confirmed = if (connectivity.isOnline()) {
            runCatching {
                protectedAuthApi.logout().let { response ->
                    response.errorBody()?.close()
                    response.code() == 204
                }
            }.getOrDefault(false)
        } else {
            false
        }
        return@withLock exitAndConditionallyClear(binding, confirmed)
    }

    suspend fun logoutAllDevices(): AccountActionResult = mutex.withLock {
        if (!connectivity.isOnline()) return@withLock AccountActionResult.OfflineRejected
        val binding = runCatching { authCoordinator.captureAccountBinding() }.getOrNull()
            ?: return@withLock AccountActionResult.SessionChanged
        val confirmed = runCatching {
            protectedAuthApi.logoutAll().let { response ->
                response.errorBody()?.close()
                response.code() == 204
            }
        }.getOrDefault(false)
        if (!confirmed) return@withLock AccountActionResult.RemoteRejected
        val result = exitAndConditionallyClear(binding, true)
        if (result is AccountActionResult.CurrentDeviceSignedOut) AccountActionResult.AllDevicesSignedOut else result
    }

    suspend fun lockOffline(): AccountActionResult = mutex.withLock {
        if (authCoordinator.state.value === LockedOffline) return@withLock AccountActionResult.Locked
        val binding = runCatching { authCoordinator.captureAccountBinding() }.getOrNull()
            ?: return@withLock AccountActionResult.SessionChanged
        if (authCoordinator.exitIfCurrent(binding, LocalExitTarget.LOCKED_OFFLINE)) {
            onLocalSessionClosed()
            AccountActionResult.Locked
        } else {
            AccountActionResult.SessionChanged
        }
    }

    suspend fun localOnlyLogout(): AccountActionResult = mutex.withLock {
        val binding = runCatching { authCoordinator.captureAccountBinding() }.getOrNull()
        if (binding != null) {
            return@withLock if (exitAndClearLocal(binding)) AccountActionResult.LocalOnlySignedOut
            else AccountActionResult.SessionChanged
        }
        val credential = runCatching { credentialStore.readCurrentCredential() }.getOrNull()
            ?: return@withLock AccountActionResult.SessionChanged
        credential.use {
            val token = it.refreshTokenCopy()
            try {
                if (!authCoordinator.exitLockedOfflineIfOwnedBy(it.userId)) return@withLock AccountActionResult.SessionChanged
                credentialStore.invalidateIfMatches(it.userId, token)
                AccountActionResult.LocalOnlySignedOut
            } finally {
                token.fill(0)
            }
        }
    }

    suspend fun prepareLocalDataDeletion(): AccountActionResult = mutex.withLock {
        if (!connectivity.isOnline()) return@withLock AccountActionResult.OfflineRejected
        val binding = runCatching { authCoordinator.captureAccountBinding() }.getOrNull()
            ?: return@withLock AccountActionResult.SessionChanged
        val risk = runCatching { authCoordinator.inspectAccountRisk(binding) }.getOrNull()
            ?: return@withLock AccountActionResult.SessionChanged
        AccountActionResult.DeletionPrepared(LocalDataDeletionConfirmation(binding, risk), risk)
    }

    suspend fun confirmLocalDataDeletion(confirmation: LocalDataDeletionConfirmation): AccountActionResult = mutex.withLock {
        val deleted = authCoordinator.deleteLocalDataIfCurrent(confirmation.binding, confirmation.risk)
        if (!deleted) return@withLock AccountActionResult.DeletionFailed
        onLocalSessionClosed()
        return@withLock try {
            rebootstrap()
            AccountActionResult.DeletionCompleted
        } catch (_: Exception) {
            AccountActionResult.DeletionFailed
        }
    }

    private suspend fun exitAndConditionallyClear(
        binding: AccountSessionBinding,
        serverConfirmed: Boolean,
    ): AccountActionResult {
        val exited = exitAndClearLocal(binding)
        return if (exited) AccountActionResult.CurrentDeviceSignedOut(serverConfirmed)
        else AccountActionResult.SessionChanged
    }

    private suspend fun exitAndClearLocal(binding: AccountSessionBinding): Boolean {
        val credential = runCatching { credentialStore.readCurrentCredential() }.getOrNull()
        val token = credential?.let {
            if (it.userId == binding.canonicalUserId) it.refreshTokenCopy() else null
        }
        try {
            if (!authCoordinator.exitIfCurrent(binding, LocalExitTarget.SIGNED_OUT)) return false
            onLocalSessionClosed()
            if (credential != null && token != null) credentialStore.invalidateIfMatches(credential.userId, token)
            return true
        } finally {
            token?.fill(0)
            credential?.close()
        }
    }

    override fun toString(): String = "LogoutCoordinator(redacted)"
}
