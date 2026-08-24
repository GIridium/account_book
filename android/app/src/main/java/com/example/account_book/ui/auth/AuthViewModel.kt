package com.example.account_book.ui.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.account_book.auth.AccessSession
import com.example.account_book.auth.AuthState
import com.example.account_book.auth.RecoveryAttempt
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import retrofit2.Response

internal enum class SignedOutPage {
    LOGIN,
    FORGOT_PASSWORD,
    RESET_PASSWORD,
}

internal class AuthUiState internal constructor(
    val page: SignedOutPage = SignedOutPage.LOGIN,
    val pendingEmail: String = "",
    val notice: String? = null,
    val isSubmitting: Boolean = false,
    val showOfflineLogoutDialog: Boolean = false,
    val showOnlineLogoutDialog: Boolean = false,
) {
    fun copy(
        page: SignedOutPage = this.page,
        pendingEmail: String = this.pendingEmail,
        notice: String? = this.notice,
        isSubmitting: Boolean = this.isSubmitting,
        showOfflineLogoutDialog: Boolean = this.showOfflineLogoutDialog,
        showOnlineLogoutDialog: Boolean = this.showOnlineLogoutDialog,
    ): AuthUiState = AuthUiState(
        page,
        pendingEmail,
        notice,
        isSubmitting,
        showOfflineLogoutDialog,
        showOnlineLogoutDialog,
    )

    override fun toString(): String = "AuthUiState(redacted)"
}

internal interface AuthUiCredentialStore {
    fun save(userId: String, refreshToken: ByteArray)
    fun invalidateIfMatches(userId: String, refreshToken: ByteArray): Boolean
    fun clear()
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
    val deviceId: String,
    val deviceName: String,
) {
    override fun toString(): String = "AuthUiDependencies(redacted)"
}

internal class AuthViewModel(
    private val dependencies: AuthUiDependencies,
) : ViewModel() {
    private val submission = Mutex()
    private val mutableUiState = MutableStateFlow(AuthUiState())

    val uiState: StateFlow<AuthUiState> = mutableUiState.asStateFlow()
    val authState: StateFlow<AuthState> = dependencies.stateMachine.state

    fun openRegistration() = launchExclusive {
        dependencies.stateMachine.beginRegistration()
        update(notice = null)
    }

    fun cancelRegistration() = launchExclusive {
        dependencies.stateMachine.cancelRegistration()
        update(page = SignedOutPage.LOGIN, notice = null)
    }

    fun openForgotPassword() = update(page = SignedOutPage.FORGOT_PASSWORD, notice = null)

    fun openResetPassword() = update(page = SignedOutPage.RESET_PASSWORD, notice = null)

    fun returnToLogin() = update(page = SignedOutPage.LOGIN, notice = null)

    fun login(identifier: String, password: String) = launchExclusive {
        if (identifier.isBlank() || password.isEmpty()) {
            update(notice = INVALID_INPUT)
            return@launchExclusive
        }
        val response = dependencies.publicAuthApi.login(
            LoginRequestDto(identifier.trim(), password, dependencies.deviceId, dependencies.deviceName),
        )
        authenticate(response, expectedCode = 200)
    }

    fun register(username: String, email: String, password: String, nickname: String?) = launchExclusive {
        if (username.isBlank() || email.isBlank() || password.isEmpty()) {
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
        if (email.isBlank()) {
            update(notice = INVALID_INPUT)
            return@launchExclusive
        }
        val normalizedEmail = email.trim()
        val response = dependencies.publicAuthApi.forgotPassword(ForgotPasswordRequestDto(normalizedEmail))
        if (response.code() == 202) {
            update(pendingEmail = normalizedEmail, notice = PASSWORD_RESET_ACCEPTED)
        } else {
            fail(response, GENERIC_FAILURE)
        }
    }

    fun resetPassword(email: String, code: String, newPassword: String) = launchExclusive {
        if (email.isBlank() || code.isBlank() || newPassword.isEmpty()) {
            update(notice = INVALID_INPUT)
            return@launchExclusive
        }
        val response = dependencies.publicAuthApi.resetPassword(
            ResetPasswordRequestDto(email.trim(), code, newPassword),
        )
        if (response.code() == 204) {
            update(page = SignedOutPage.LOGIN, notice = PASSWORD_RESET_COMPLETE)
        } else {
            fail(response, RESET_REJECTED)
        }
    }

    fun retryLockedSession() = launchExclusive {
        dependencies.stateMachine.retryBootstrap()
    }

    fun showOfflineLogout() = update(showOfflineLogoutDialog = true, notice = null)

    fun dismissOfflineLogout() = update(showOfflineLogoutDialog = false)

    fun confirmOfflineLogout() = launchExclusive {
        dependencies.stateMachine.lockCurrentSession()
        dependencies.credentialStore.clear()
        dependencies.stateMachine.signOut()
        update(page = SignedOutPage.LOGIN, notice = null, showOfflineLogoutDialog = false)
    }

    fun showOnlineLogout() = update(showOnlineLogoutDialog = true, notice = null)

    fun dismissOnlineLogout() = update(showOnlineLogoutDialog = false)

    fun onlineLogout() = launchExclusive {
        val response = dependencies.protectedAuthApi.logout()
        if (response.code() == 204) {
            dependencies.stateMachine.lockCurrentSession()
            dependencies.credentialStore.clear()
            dependencies.stateMachine.signOut()
            update(page = SignedOutPage.LOGIN, notice = null, showOnlineLogoutDialog = false)
        } else {
            fail(response, GENERIC_FAILURE)
            update(showOnlineLogoutDialog = false)
        }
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
        require(response.accessToken.toByteArray(Charsets.UTF_8).size in 1..AccessSession.MAX_TOKEN_BYTES) {
            "CONTROLLED_RESPONSE_FAILURE"
        }
        require(response.refreshToken.toByteArray(Charsets.UTF_8).size in 1..AccessSession.MAX_TOKEN_BYTES) {
            "CONTROLLED_RESPONSE_FAILURE"
        }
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
    ) {
        mutableUiState.value = AuthUiState(
            page,
            pendingEmail,
            notice,
            isSubmitting,
            showOfflineLogoutDialog,
            showOnlineLogoutDialog,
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
        const val LOGIN_REJECTED = "登录信息无效，请检查后重试。"
        const val REGISTRATION_REJECTED = "无法完成注册，请检查信息后重试。"
        const val REGISTRATION_ACCEPTED = "请检查邮箱并输入验证码。"
        const val REGISTRATION_UNCERTAIN = "注册结果暂无法确认；如账号符合条件，验证邮件将会发送。"
        const val VERIFICATION_ACCEPTED = "如果账号符合条件，验证邮件将会发送。"
        const val PASSWORD_RESET_ACCEPTED = "如果账号符合条件，重置邮件将会发送。"
        const val PASSWORD_RESET_COMPLETE = "密码已重置，请重新登录。"
        const val RESET_REJECTED = "无法重置密码，请检查信息后重试。"
        const val ACCESS_REJECTED = "当前操作不被允许。"
        const val CONFLICT = "当前信息无法使用，请检查后重试。"
        const val RATE_LIMITED = "操作过于频繁，请稍后重试。"
        const val SERVICE_UNAVAILABLE = "服务暂时不可用，请稍后重试。"
        const val CONTROLLED_RESPONSE_FAILURE = "服务响应无法验证，请稍后重试。"
        const val LOCAL_DATA_FAILURE = "本地安全数据不可用。"
        const val GENERIC_FAILURE = "操作未完成，请稍后重试。"
    }
}
