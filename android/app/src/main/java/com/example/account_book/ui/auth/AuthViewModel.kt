package com.example.account_book.ui.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.account_book.auth.AccessSession
import com.example.account_book.auth.AuthState
import com.example.account_book.auth.Authenticated
import com.example.account_book.auth.AccountActionResult
import com.example.account_book.auth.LocalAccountRisk
import com.example.account_book.auth.LocalDataDeletionConfirmation
import com.example.account_book.auth.LogoutCoordinator
import com.example.account_book.auth.RecoveryAttempt
import com.example.account_book.auth.requireValidRawToken
import com.example.account_book.network.api.ProtectedAuthApi
import com.example.account_book.network.api.PublicAuthApi
import com.example.account_book.network.model.v5.AuthTokenResponseDto
import com.example.account_book.network.model.v5.ForgotPasswordRequestDto
import com.example.account_book.network.model.v5.LoginRequestDto
import com.example.account_book.network.model.v5.RegisterRequestDto
import com.example.account_book.network.model.v5.ResendVerificationRequestDto
import com.example.account_book.network.model.v5.ResetPasswordRequestDto
import com.example.account_book.network.model.v5.VerifyEmailRequestDto
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import retrofit2.Response

internal enum class SignedOutPage {
    LOGIN,
    PASSWORD_RECOVERY,
}

internal class AuthUiState internal constructor(
    val page: SignedOutPage = SignedOutPage.LOGIN,
    val pendingEmail: String = "",
    val notice: String? = null,
    val isSubmitting: Boolean = false,
    val showOfflineLogoutDialog: Boolean = false,
    val showOnlineLogoutDialog: Boolean = false,
    val accountActionOnline: Boolean = false,
    val accountRisk: LocalAccountRisk = LocalAccountRisk.UNKNOWN,
    val showLocalDataDeletionDialog: Boolean = false,
    val deletionNeedsFinalConfirmation: Boolean = false,
    val recoveryWaitSeconds: Long = 0,
    val accountSummary: AccountSummary? = null,
    val accountSummaryState: AccountSummaryState = AccountSummaryState.IDLE,
) {
    fun copy(
        page: SignedOutPage = this.page,
        pendingEmail: String = this.pendingEmail,
        notice: String? = this.notice,
        isSubmitting: Boolean = this.isSubmitting,
        showOfflineLogoutDialog: Boolean = this.showOfflineLogoutDialog,
        showOnlineLogoutDialog: Boolean = this.showOnlineLogoutDialog,
        accountActionOnline: Boolean = this.accountActionOnline,
        accountRisk: LocalAccountRisk = this.accountRisk,
        showLocalDataDeletionDialog: Boolean = this.showLocalDataDeletionDialog,
        deletionNeedsFinalConfirmation: Boolean = this.deletionNeedsFinalConfirmation,
        recoveryWaitSeconds: Long = this.recoveryWaitSeconds,
        accountSummary: AccountSummary? = this.accountSummary,
        accountSummaryState: AccountSummaryState = this.accountSummaryState,
    ): AuthUiState = AuthUiState(
        page,
        pendingEmail,
        notice,
        isSubmitting,
        showOfflineLogoutDialog,
        showOnlineLogoutDialog,
        accountActionOnline,
        accountRisk,
        showLocalDataDeletionDialog,
        deletionNeedsFinalConfirmation,
        recoveryWaitSeconds,
        accountSummary,
        accountSummaryState,
    )

    override fun toString(): String = "AuthUiState(redacted)"
}

internal interface AuthUiCredentialStore {
    fun save(userId: String, refreshToken: ByteArray)
    fun invalidateIfMatches(userId: String, refreshToken: ByteArray): Boolean
}

internal interface AuthUiStateMachine {
    val state: StateFlow<AuthState>

    suspend fun beginRegistration()
    suspend fun cancelRegistration()
    suspend fun awaitEmailVerification()
    suspend fun beginAuthentication(userId: String): RecoveryAttempt
    suspend fun completeAuthentication(attempt: RecoveryAttempt, session: AccessSession): Boolean
    suspend fun signOut()
    suspend fun lockCurrentSession()
    suspend fun retryBootstrap()
    suspend fun fatalLocalDataError()
}

internal class AuthUiDependencies(
    val publicAuthApi: PublicAuthApi,
    val protectedAuthApi: ProtectedAuthApi,
    val credentialStore: AuthUiCredentialStore,
    val stateMachine: AuthUiStateMachine,
    val logoutCoordinator: LogoutCoordinator? = null,
    val deviceId: String,
    val deviceName: String,
) {
    override fun toString(): String = "AuthUiDependencies(redacted)"
}

internal data class AccountSummary(
    val username: String,
    val email: String?,
    val nickname: String?,
)

internal enum class AccountSummaryState {
    IDLE,
    LOADING,
    LOADED,
    RETRYABLE_FAILURE,
    REAUTHENTICATION_REQUIRED,
    LOCAL_FAILURE,
}

internal class AuthViewModel(
    private val dependencies: AuthUiDependencies,
    private val recoveryPolicy: PasswordRecoveryPolicy = PasswordRecoveryPolicy(),
) : ViewModel() {
    private val submission = Mutex()
    private val mutableUiState = MutableStateFlow(AuthUiState())
    private var deletionConfirmation: LocalDataDeletionConfirmation? = null
    private var recoveryCountdownJob: Job? = null
    private var accountSummaryJob: Job? = null
    private var accountSummaryOwner: String? = null
    private var accountSummaryRequestId = 0L

    val uiState: StateFlow<AuthUiState> = mutableUiState.asStateFlow()
    val authState: StateFlow<AuthState> = dependencies.stateMachine.state

    init {
        viewModelScope.launch {
            dependencies.stateMachine.state.collect { state ->
                if (state !== Authenticated) clearAccountSummary()
            }
        }
    }

    fun openRegistration() = launchExclusive {
        dependencies.stateMachine.beginRegistration()
        update(notice = null)
    }

    fun cancelRegistration() = launchExclusive {
        dependencies.stateMachine.cancelRegistration()
        update(page = SignedOutPage.LOGIN, notice = null)
    }

    fun openForgotPassword() = update(page = SignedOutPage.PASSWORD_RECOVERY, notice = null)

    fun returnToLogin() = update(page = SignedOutPage.LOGIN, notice = null)

    fun login(identifier: String, password: String) = launchExclusive {
        if (AuthInputValidation.loginIdentifier(identifier) != null ||
            AuthInputValidation.loginPassword(password) != null
        ) {
            update(notice = INVALID_INPUT)
            return@launchExclusive
        }
        val response = dependencies.publicAuthApi.login(
            LoginRequestDto(identifier.trim(), password, dependencies.deviceId, dependencies.deviceName),
        )
        authenticate(response, expectedCode = 200)
    }

    fun register(username: String, email: String, password: String, nickname: String?) = launchExclusive {
        if (AuthInputValidation.registrationUsername(username) != null ||
            AuthInputValidation.email(email) != null ||
            AuthInputValidation.newPassword(password) != null
        ) {
            update(notice = INVALID_INPUT)
            return@launchExclusive
        }
        val normalizedEmail = email.trim()
        val response = dependencies.publicAuthApi.register(
            RegisterRequestDto(username.trim(), normalizedEmail, password, nickname?.trim()?.takeIf(String::isNotEmpty)),
        )
        if (response.code() == 201 && response.body() != null) {
            update(pendingEmail = normalizedEmail, notice = REGISTRATION_ACCEPTED)
            dependencies.stateMachine.awaitEmailVerification()
        } else if (response.code() in 500..599) {
            closeError(response)
            update(pendingEmail = normalizedEmail, notice = REGISTRATION_UNCERTAIN)
            dependencies.stateMachine.awaitEmailVerification()
        } else {
            fail(response, REGISTRATION_REJECTED)
        }
    }

    fun verifyEmail(email: String, code: String) = launchExclusive {
        if (email.isBlank() || code.isBlank()) {
            update(notice = INVALID_INPUT)
            return@launchExclusive
        }
        val response = dependencies.publicAuthApi.verifyEmail(
            VerifyEmailRequestDto(email.trim(), code, dependencies.deviceId, dependencies.deviceName),
        )
        authenticate(response, expectedCode = 200)
    }

    fun resendVerification(email: String) = launchExclusive {
        if (email.isBlank()) {
            update(notice = INVALID_INPUT)
            return@launchExclusive
        }
        val response = dependencies.publicAuthApi.resendVerification(ResendVerificationRequestDto(email.trim()))
        if (response.code() == 202) {
            update(notice = VERIFICATION_ACCEPTED)
        } else {
            fail(response, GENERIC_FAILURE)
        }
    }

    fun forgotPassword(email: String) = launchExclusive {
        if (AuthInputValidation.email(email) != null) {
            update(notice = INVALID_INPUT)
            return@launchExclusive
        }
        if (!recoveryPolicy.canSend()) {
            updateRecoveryWait()
            return@launchExclusive
        }
        val normalizedEmail = email.trim()
        val response = dependencies.publicAuthApi.forgotPassword(ForgotPasswordRequestDto(normalizedEmail))
        if (response.code() == 202) {
            recoveryPolicy.accepted()
            update(pendingEmail = normalizedEmail, notice = PASSWORD_RESET_ACCEPTED)
            startRecoveryCountdown()
        } else if (response.code() == 429) {
            val result = recoveryPolicy.rateLimited(response.headers()["Retry-After"])
            closeError(response)
            if (result == RetryAfterResult.Accepted) {
                update(notice = PasswordRecoveryPolicy.waitMessage(recoveryPolicy.remainingSeconds()))
                startRecoveryCountdown()
            } else {
                update(notice = RATE_LIMITED)
            }
        } else {
            fail(response, GENERIC_FAILURE)
        }
    }

    fun resetPassword(email: String, code: String, newPassword: String) = launchExclusive {
        if (AuthInputValidation.email(email) != null ||
            AuthInputValidation.verificationCode(code) != null ||
            AuthInputValidation.newPassword(newPassword) != null
        ) {
            update(notice = INVALID_INPUT)
            return@launchExclusive
        }
        val response = dependencies.publicAuthApi.resetPassword(
            ResetPasswordRequestDto(email.trim(), code, newPassword),
        )
        if (response.code() == 204) {
            recoveryCountdownJob?.cancel()
            update(page = SignedOutPage.LOGIN, notice = PASSWORD_RESET_COMPLETE)
        } else {
            fail(response, RESET_REJECTED)
        }
    }

    fun retryLockedSession() = launchExclusive {
        dependencies.stateMachine.retryBootstrap()
    }

    fun showOfflineLogout() = launchExclusive {
        val coordinator = requireNotNull(dependencies.logoutCoordinator) { "ACCOUNT_ACTIONS_UNAVAILABLE" }
        update(
            showOfflineLogoutDialog = true,
            showOnlineLogoutDialog = false,
            accountActionOnline = false,
            accountRisk = coordinator.inspectCurrentRisk(),
            notice = null,
        )
    }

    fun dismissOfflineLogout() = update(showOfflineLogoutDialog = false)

    fun confirmOfflineLogout() = localOnlyLogout()

    fun showOnlineLogout() = launchExclusive {
        val coordinator = requireNotNull(dependencies.logoutCoordinator) { "ACCOUNT_ACTIONS_UNAVAILABLE" }
        update(
            showOnlineLogoutDialog = true,
            showOfflineLogoutDialog = false,
            accountActionOnline = coordinator.isOnline(),
            accountRisk = coordinator.inspectCurrentRisk(),
            notice = null,
        )
    }

    fun dismissOnlineLogout() = update(showOnlineLogoutDialog = false)

    fun onlineLogout() = logoutCurrentDevice()

    fun logoutCurrentDevice() = runAccountAction { it.logoutCurrentDevice() }

    fun logoutAllDevices() = runAccountAction { it.logoutAllDevices() }

    fun lockOffline() = runAccountAction { it.lockOffline() }

    fun localOnlyLogout() = runAccountAction { it.localOnlyLogout() }

    fun showLocalDataDeletion() = launchExclusive {
        val coordinator = requireNotNull(dependencies.logoutCoordinator) { "ACCOUNT_ACTIONS_UNAVAILABLE" }
        when (val result = coordinator.prepareLocalDataDeletion()) {
            is AccountActionResult.DeletionPrepared -> {
                deletionConfirmation = result.confirmation
                update(
                    showLocalDataDeletionDialog = true,
                    deletionNeedsFinalConfirmation = false,
                    accountRisk = result.risk,
                    notice = null,
                )
            }
            else -> applyAccountResult(result)
        }
    }

    fun requestFinalLocalDataDeletionConfirmation() = update(deletionNeedsFinalConfirmation = true)

    fun dismissLocalDataDeletion() {
        deletionConfirmation = null
        update(showLocalDataDeletionDialog = false, deletionNeedsFinalConfirmation = false)
    }

    fun confirmLocalDataDeletion() = launchExclusive {
        val coordinator = requireNotNull(dependencies.logoutCoordinator) { "ACCOUNT_ACTIONS_UNAVAILABLE" }
        val confirmation = deletionConfirmation ?: return@launchExclusive
        deletionConfirmation = null
        applyAccountResult(coordinator.confirmLocalDataDeletion(confirmation))
    }

    private fun runAccountAction(action: suspend (LogoutCoordinator) -> AccountActionResult) = launchExclusive {
        val coordinator = requireNotNull(dependencies.logoutCoordinator) { "ACCOUNT_ACTIONS_UNAVAILABLE" }
        applyAccountResult(action(coordinator))
    }

    private fun applyAccountResult(result: AccountActionResult) {
        update(
            page = SignedOutPage.LOGIN,
            notice = result.notice,
            showOfflineLogoutDialog = false,
            showOnlineLogoutDialog = false,
            showLocalDataDeletionDialog = false,
            deletionNeedsFinalConfirmation = false,
        )
    }

    internal fun setPendingEmailForTest(email: String) = update(pendingEmail = email)

    private suspend fun authenticate(response: Response<AuthTokenResponseDto>, expectedCode: Int) {
        if (response.code() != expectedCode) {
            fail(response, LOGIN_REJECTED)
            return
        }
        val tokenResponse = response.body()
        val validated = try {
            validateTokenResponse(tokenResponse)
        } catch (_: Exception) {
            update(notice = CONTROLLED_RESPONSE_FAILURE)
            return
        }
        val refreshBytes = validated.refreshToken.toByteArray(Charsets.UTF_8)
        try {
            dependencies.credentialStore.save(validated.session.canonicalUserId, refreshBytes)
            val attempt = dependencies.stateMachine.beginAuthentication(validated.session.canonicalUserId)
            if (!dependencies.stateMachine.completeAuthentication(attempt, validated.session)) {
                dependencies.credentialStore.invalidateIfMatches(validated.session.canonicalUserId, refreshBytes)
                update(notice = LOCAL_DATA_FAILURE)
            } else {
                update(page = SignedOutPage.LOGIN, notice = null)
            }
        } catch (_: Exception) {
            runCatching {
                dependencies.credentialStore.invalidateIfMatches(validated.session.canonicalUserId, refreshBytes)
            }
            update(notice = LOCAL_DATA_FAILURE)
        } finally {
            refreshBytes.fill(0)
        }
    }

    private fun validateTokenResponse(response: AuthTokenResponseDto?): ValidatedLogin {
        requireNotNull(response) { "CONTROLLED_RESPONSE_FAILURE" }
        require(response.tokenType == "Bearer") { "CONTROLLED_RESPONSE_FAILURE" }
        require(response.user.accountStatus == "ACTIVE") { "CONTROLLED_RESPONSE_FAILURE" }
        requireValidRawToken(response.accessToken)
        requireValidRawToken(response.refreshToken)
        val session = AccessSession.create(
            canonicalUserId = response.user.id,
            accessToken = response.accessToken,
            generation = 0,
            sessionId = response.sessionId.toString(),
            accessTokenExpiresInSeconds = response.accessTokenExpiresInSeconds,
            refreshTokenExpiresInSeconds = response.refreshTokenExpiresInSeconds,
        )
        return ValidatedLogin(session, response.refreshToken)
    }

    private fun fail(response: Response<*>, defaultMessage: String) {
        val status = response.code()
        closeError(response)
        val message = when (status) {
            400 -> defaultMessage
            401 -> LOGIN_REJECTED
            403 -> ACCESS_REJECTED
            404 -> defaultMessage
            409 -> CONFLICT
            429 -> RATE_LIMITED
            in 500..599 -> SERVICE_UNAVAILABLE
            else -> GENERIC_FAILURE
        }
        update(notice = message)
    }

    private fun closeError(response: Response<*>) {
        response.errorBody()?.close()
    }

    fun loadAccountSummary(expectedOwner: String) {
        if (dependencies.stateMachine.state.value !== Authenticated) {
            clearAccountSummary()
            return
        }
        if (accountSummaryOwner == expectedOwner && mutableUiState.value.accountSummaryState != AccountSummaryState.IDLE) {
            return
        }
        startAccountSummaryLoad(expectedOwner)
    }

    fun retryAccountSummary(expectedOwner: String) {
        if (accountSummaryOwner != expectedOwner ||
            mutableUiState.value.accountSummaryState != AccountSummaryState.RETRYABLE_FAILURE ||
            dependencies.stateMachine.state.value !== Authenticated
        ) {
            return
        }
        startAccountSummaryLoad(expectedOwner)
    }

    suspend fun refreshAccountSummary(expectedOwner: String) {
        if (dependencies.stateMachine.state.value !== Authenticated) return
        if (accountSummaryOwner != expectedOwner || accountSummaryJob?.isActive != true) {
            startAccountSummaryLoad(expectedOwner)
        }
        accountSummaryJob?.join()
    }

    private fun startAccountSummaryLoad(expectedOwner: String) {
        accountSummaryJob?.cancel()
        accountSummaryOwner = expectedOwner
        val requestId = ++accountSummaryRequestId
        update(accountSummary = null, accountSummaryState = AccountSummaryState.LOADING)
        accountSummaryJob = viewModelScope.launch {
            try {
                val response = dependencies.protectedAuthApi.me()
                if (!isCurrentAccountSummaryRequest(expectedOwner, requestId)) {
                    closeError(response)
                    return@launch
                }
                val body = response.body()
                when {
                    response.code() == 200 && body != null && body.id == expectedOwner -> update(
                        accountSummary = AccountSummary(body.username, body.email, body.nickname),
                        accountSummaryState = AccountSummaryState.LOADED,
                    )
                    response.code() in 401..403 -> {
                        closeError(response)
                        update(accountSummary = null, accountSummaryState = AccountSummaryState.REAUTHENTICATION_REQUIRED)
                    }
                    response.code() in 500..599 -> {
                        closeError(response)
                        update(accountSummary = null, accountSummaryState = AccountSummaryState.RETRYABLE_FAILURE)
                    }
                    else -> {
                        closeError(response)
                        update(accountSummary = null, accountSummaryState = AccountSummaryState.LOCAL_FAILURE)
                    }
                }
            } catch (cancellation: kotlinx.coroutines.CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                if (isCurrentAccountSummaryRequest(expectedOwner, requestId)) {
                    update(accountSummary = null, accountSummaryState = AccountSummaryState.RETRYABLE_FAILURE)
                }
            } finally {
                if (isCurrentAccountSummaryRequest(expectedOwner, requestId)) accountSummaryJob = null
            }
        }
    }

    private fun isCurrentAccountSummaryRequest(expectedOwner: String, requestId: Long): Boolean =
        accountSummaryOwner == expectedOwner &&
            accountSummaryRequestId == requestId &&
            dependencies.stateMachine.state.value === Authenticated

    private fun clearAccountSummary() {
        accountSummaryJob?.cancel()
        accountSummaryJob = null
        accountSummaryOwner = null
        accountSummaryRequestId += 1
        update(accountSummary = null, accountSummaryState = AccountSummaryState.IDLE)
    }

    private fun startRecoveryCountdown() {
        recoveryCountdownJob?.cancel()
        recoveryCountdownJob = viewModelScope.launch {
            do {
                updateRecoveryWait()
                if (recoveryPolicy.remainingSeconds() > 0) delay(250)
            } while (recoveryPolicy.remainingSeconds() > 0)
            updateRecoveryWait()
        }
    }

    private fun updateRecoveryWait() {
        val seconds = recoveryPolicy.remainingSeconds()
        val currentNotice = mutableUiState.value.notice
        update(
            recoveryWaitSeconds = seconds,
            notice = when {
                recoveryPolicy.serverWaitActive() && seconds > 0 -> PasswordRecoveryPolicy.waitMessage(seconds)
                seconds == 0L && currentNotice?.startsWith("请求次数较多，请在 ") == true -> null
                else -> currentNotice
            },
        )
    }

    private fun launchExclusive(block: suspend () -> Unit) {
        if (!submission.tryLock()) return
        update(isSubmitting = true, notice = null)
        viewModelScope.launch {
            try {
                block()
            } catch (_: Exception) {
                update(notice = SERVICE_UNAVAILABLE)
            } finally {
                update(isSubmitting = false)
                submission.unlock()
            }
        }
    }

    private fun update(
        page: SignedOutPage = mutableUiState.value.page,
        pendingEmail: String = mutableUiState.value.pendingEmail,
        notice: String? = mutableUiState.value.notice,
        isSubmitting: Boolean = mutableUiState.value.isSubmitting,
        showOfflineLogoutDialog: Boolean = mutableUiState.value.showOfflineLogoutDialog,
        showOnlineLogoutDialog: Boolean = mutableUiState.value.showOnlineLogoutDialog,
        accountActionOnline: Boolean = mutableUiState.value.accountActionOnline,
        accountRisk: LocalAccountRisk = mutableUiState.value.accountRisk,
        showLocalDataDeletionDialog: Boolean = mutableUiState.value.showLocalDataDeletionDialog,
        deletionNeedsFinalConfirmation: Boolean = mutableUiState.value.deletionNeedsFinalConfirmation,
        recoveryWaitSeconds: Long = mutableUiState.value.recoveryWaitSeconds,
        accountSummary: AccountSummary? = mutableUiState.value.accountSummary,
        accountSummaryState: AccountSummaryState = mutableUiState.value.accountSummaryState,
    ) {
        mutableUiState.value = AuthUiState(
            page,
            pendingEmail,
            notice,
            isSubmitting,
            showOfflineLogoutDialog,
            showOnlineLogoutDialog,
            accountActionOnline,
            accountRisk,
            showLocalDataDeletionDialog,
            deletionNeedsFinalConfirmation,
            recoveryWaitSeconds,
            accountSummary,
            accountSummaryState,
        )
    }

    override fun toString(): String = "AuthViewModel(redacted)"

    internal class Factory(
        private val dependencies: AuthUiDependencies,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass == AuthViewModel::class.java) { "UNSUPPORTED_VIEW_MODEL" }
            return AuthViewModel(dependencies) as T
        }
    }

    private class ValidatedLogin(
        val session: AccessSession,
        val refreshToken: String,
    )

    private companion object {
        const val INVALID_INPUT = "请完整填写所需信息。"
        const val LOGIN_REJECTED = "账号或密码错误。"
        const val REGISTRATION_REJECTED = "无法完成注册，请检查信息后重试。"
        const val REGISTRATION_ACCEPTED = "请检查邮箱并输入验证码。"
        const val REGISTRATION_UNCERTAIN = "注册结果暂无法确认；如账号符合条件，验证邮件将会发送。"
        const val VERIFICATION_ACCEPTED = "如果账号符合条件，验证邮件将会发送。"
        const val PASSWORD_RESET_ACCEPTED = "如果账号符合条件，重置邮件将会发送。"
        const val PASSWORD_RESET_COMPLETE = "密码已修改，请使用新密码登录。"
        const val RESET_REJECTED = "验证码错误或已过期，请重新获取。"
        const val ACCESS_REJECTED = "当前操作不被允许。"
        const val CONFLICT = "当前信息无法使用，请检查后重试。"
        const val RATE_LIMITED = "操作过于频繁，请稍后重试。"
        const val SERVICE_UNAVAILABLE = "服务暂时不可用，请稍后重试。"
        const val CONTROLLED_RESPONSE_FAILURE = "服务响应无法验证，请稍后重试。"
        const val LOCAL_DATA_FAILURE = "本地安全数据不可用。"
        const val GENERIC_FAILURE = "操作未完成，请稍后重试。"
        const val ACCOUNT_SUMMARY_UNAVAILABLE = "账户信息暂时无法更新。"
    }
}
