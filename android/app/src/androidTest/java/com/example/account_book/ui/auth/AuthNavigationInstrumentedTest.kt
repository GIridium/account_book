package com.example.account_book.ui.auth

import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.account_book.auth.AccessSession
import com.example.account_book.auth.AuthState
import com.example.account_book.auth.Authenticated
import com.example.account_book.auth.AwaitingEmailVerification
import com.example.account_book.auth.FatalLocalDataError
import com.example.account_book.auth.LockedOffline
import com.example.account_book.auth.RecoveryAttempt
import com.example.account_book.auth.Registering
import com.example.account_book.auth.RestoringSession
import com.example.account_book.auth.SignedOut
import com.example.account_book.network.api.ProtectedAuthApi
import com.example.account_book.network.api.PublicAuthApi
import com.example.account_book.network.model.v5.AuthTokenResponseDto
import com.example.account_book.network.model.v5.ForgotPasswordRequestDto
import com.example.account_book.network.model.v5.GenericAcceptedResponseDto
import com.example.account_book.network.model.v5.LoginRequestDto
import com.example.account_book.network.model.v5.RegisterRequestDto
import com.example.account_book.network.model.v5.ResendVerificationRequestDto
import com.example.account_book.network.model.v5.ResetPasswordRequestDto
import com.example.account_book.network.model.v5.UserResponseDto
import com.example.account_book.network.model.v5.VerifyEmailRequestDto
import com.example.account_book.ui.theme.AccountBookTheme
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import retrofit2.Response

@RunWith(AndroidJUnit4::class)
class AuthNavigationInstrumentedTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun allAuthRoutesRemainInsideTheAuthenticationRootAndBusinessEntriesStayAbsent() {
        val fixture = AuthUiFixture()
        setRoot(fixture.viewModel)

        composeRule.onAllNodesWithText("登录", substring = false).assertCountEquals(2)
        composeRule.onNodeWithText("创建账号").performClick()
        composeRule.onAllNodesWithText("注册账号", substring = false).assertCountEquals(2)
        composeRule.onNodeWithText("返回登录").performClick()
        composeRule.onAllNodesWithText("登录", substring = false).assertCountEquals(2)

        composeRule.onNodeWithText("忘记密码").performClick()
        composeRule.onNodeWithText("找回密码").assertIsDisplayed()
        composeRule.onNodeWithText("发送验证码").assertIsDisplayed()
        composeRule.onNodeWithText("验证码").assertIsDisplayed()
        composeRule.onNodeWithText("新密码").assertIsDisplayed()
        composeRule.onNodeWithText("确认新密码").assertIsDisplayed()
        composeRule.onNodeWithText("重置密码").assertIsDisplayed()
        composeRule.onNodeWithText("返回登录").performClick()

        fixture.machine.state.value = AwaitingEmailVerification
        fixture.viewModel.setPendingEmailForTest(TEST_EMAIL)
        composeRule.onNodeWithText("验证邮箱").assertIsDisplayed()

        fixture.machine.state.value = FatalLocalDataError
        composeRule.onNodeWithText("本地安全数据不可用").assertIsDisplayed()

        fixture.machine.state.value = Authenticated
        composeRule.onNodeWithText("账本组件准备中").assertIsDisplayed()

        listOf("首页", "账目", "预算", "AI", "共享账本", "添加账本").forEach { forbidden ->
            composeRule.onAllNodesWithText(forbidden, substring = true).assertCountEquals(0)
        }
    }

    @Test
    fun passwordAndVerificationCodeClearOnStateRestorationWhileOrdinaryEmailSurvives() {
        val fixture = AuthUiFixture()
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent {
            AccountBookTheme(dynamicColor = false) { AuthStateRoot(fixture.viewModel) }
        }

        composeRule.onNodeWithTag(AuthTestTags.LOGIN_IDENTIFIER).performTextInput(TEST_EMAIL)
        composeRule.onNodeWithTag(AuthTestTags.LOGIN_PASSWORD).performTextInput(TEST_PASSWORD)
        restoration.emulateSavedInstanceStateRestore()
        composeRule.onNodeWithTag(AuthTestTags.LOGIN_IDENTIFIER).assertTextContains(TEST_EMAIL)
        assertEditableTextEmpty(AuthTestTags.LOGIN_PASSWORD)

        composeRule.onNodeWithText("忘记密码").performClick()
        composeRule.onNodeWithTag(AuthTestTags.RECOVERY_EMAIL).performTextInput(TEST_EMAIL)
        composeRule.onNodeWithTag(AuthTestTags.RECOVERY_CODE).performTextInput(TEST_CODE)
        composeRule.onNodeWithTag(AuthTestTags.RECOVERY_PASSWORD).performTextInput(TEST_PASSWORD)
        composeRule.onNodeWithTag(AuthTestTags.RECOVERY_CONFIRMATION).performTextInput(TEST_PASSWORD)
        restoration.emulateSavedInstanceStateRestore()
        composeRule.onNodeWithTag(AuthTestTags.RECOVERY_EMAIL).assertTextContains(TEST_EMAIL)
        assertEditableTextEmpty(AuthTestTags.RECOVERY_CODE)
        assertEditableTextEmpty(AuthTestTags.RECOVERY_PASSWORD)
        assertEditableTextEmpty(AuthTestTags.RECOVERY_CONFIRMATION)

        composeRule.onNodeWithText("返回登录").performClick()

        fixture.machine.state.value = AwaitingEmailVerification
        fixture.viewModel.setPendingEmailForTest(TEST_EMAIL)
        composeRule.onNodeWithTag(AuthTestTags.VERIFICATION_CODE).performTextInput(TEST_CODE)
        restoration.emulateSavedInstanceStateRestore()
        composeRule.onNodeWithText(TEST_EMAIL).assertIsDisplayed()
        assertEditableTextEmpty(AuthTestTags.VERIFICATION_CODE)
    }

    @Test
    fun lockedOfflineIsNotLoginAndKeepsExplicitOfflineActionsReachable() {
        val fixture = AuthUiFixture(initialState = LockedOffline)
        setRoot(fixture.viewModel)

        composeRule.onNodeWithText("应用已离线锁定").assertIsDisplayed()
        composeRule.onAllNodesWithText("登录", substring = false).assertCountEquals(0)
        composeRule.onNodeWithText("离线退出选项").assertIsDisplayed()
        assertEquals(0, fixture.machine.databaseDeleteCalls)
        assertTrue(fixture.machine.localSignOutCalls == 0)
    }

    private fun setRoot(viewModel: AuthViewModel) {
        composeRule.setContent {
            AccountBookTheme(dynamicColor = false) { AuthStateRoot(viewModel) }
        }
    }

    private fun assertEditableTextEmpty(tag: String) {
        val editable = composeRule.onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.EditableText]
        assertEquals("", editable.text)
    }

    private companion object {
        const val TEST_EMAIL = "task16-user@example.invalid"
        const val TEST_PASSWORD = "task16-password-marker"
        const val TEST_CODE = "123456"
    }
}

internal class AuthUiFixture(
    initialState: AuthState = SignedOut,
    val api: FakePublicAuthApi = FakePublicAuthApi(),
    val protectedApi: FakeProtectedAuthApi = FakeProtectedAuthApi(),
) {
    val machine = FakeAuthUiStateMachine(initialState)
    val credentials = FakeAuthUiCredentialStore()
    val viewModel = AuthViewModel(
        AuthUiDependencies(
            publicAuthApi = api,
            protectedAuthApi = protectedApi,
            credentialStore = credentials,
            stateMachine = machine,
            deviceId = "00000000-0000-4000-8000-000000000281",
            deviceName = "Task 16 test device",
        ),
    )
}

internal class FakeAuthUiStateMachine(initialState: AuthState) : AuthUiStateMachine {
    override val state = MutableStateFlow(initialState)
    var localSignOutCalls = 0
    var lockCalls = 0
    var retryCalls = 0
    var databaseDeleteCalls = 0
    var completedOwner: String? = null
    var beginAuthenticationCalls = 0
    var completeAuthenticationCalls = 0
    var databaseOpenCalls = 0

    override suspend fun beginRegistration() { state.value = Registering }
    override suspend fun cancelRegistration() { state.value = SignedOut }
    override suspend fun awaitEmailVerification() { state.value = AwaitingEmailVerification }
    override suspend fun beginAuthentication(userId: String): RecoveryAttempt {
        beginAuthenticationCalls += 1
        state.value = RestoringSession
        return RecoveryAttempt(1)
    }
    override suspend fun completeAuthentication(attempt: RecoveryAttempt, session: AccessSession): Boolean {
        completeAuthenticationCalls += 1
        databaseOpenCalls += 1
        completedOwner = session.canonicalUserId
        state.value = Authenticated
        return true
    }
    override suspend fun signOut() { localSignOutCalls += 1; state.value = SignedOut }
    override suspend fun lockCurrentSession() { lockCalls += 1; state.value = LockedOffline }
    override suspend fun retryBootstrap() { retryCalls += 1 }
    override suspend fun fatalLocalDataError() { state.value = FatalLocalDataError }
}

internal class FakeAuthUiCredentialStore : AuthUiCredentialStore {
    var saveCalls = 0
    var invalidationCalls = 0
    var savedOwner: String? = null

    override fun save(userId: String, refreshToken: ByteArray) {
        saveCalls += 1
        savedOwner = userId
    }
    override fun invalidateIfMatches(userId: String, refreshToken: ByteArray): Boolean {
        invalidationCalls += 1
        return true
    }
}

internal open class FakePublicAuthApi : PublicAuthApi {
    var loginCalls = 0
    var registerCalls = 0
    var verifyCalls = 0
    var resendCalls = 0
    var forgotCalls = 0
    var resetCalls = 0

    var loginResponse: Response<AuthTokenResponseDto> = Response.error(401, "{}".toResponseBody())
    var registerResponse: Response<UserResponseDto> = Response.error(409, "{}".toResponseBody())
    var verifyResponse: Response<AuthTokenResponseDto> = Response.error(400, "{}".toResponseBody())
    var resendResponse: Response<GenericAcceptedResponseDto> = Response.success(202, GenericAcceptedResponseDto("server text"))
    var forgotResponse: Response<GenericAcceptedResponseDto> = Response.success(202, GenericAcceptedResponseDto("server text"))
    var resetResponse: Response<Unit> = Response.success<Unit>(204, null)

    override suspend fun register(request: RegisterRequestDto) = registerResponse.also { registerCalls += 1 }
    override suspend fun verifyEmail(request: VerifyEmailRequestDto) = verifyResponse.also { verifyCalls += 1 }
    override suspend fun resendVerification(request: ResendVerificationRequestDto) = resendResponse.also { resendCalls += 1 }
    override suspend fun login(request: LoginRequestDto) = loginResponse.also { loginCalls += 1 }
    override suspend fun forgotPassword(request: ForgotPasswordRequestDto) = forgotResponse.also { forgotCalls += 1 }
    override suspend fun resetPassword(request: ResetPasswordRequestDto) = resetResponse.also { resetCalls += 1 }
}

internal class FakeProtectedAuthApi : ProtectedAuthApi {
    var logoutCalls = 0
    var logoutResponse: Response<Unit> = Response.success<Unit>(204, null)

    override suspend fun me(): Response<UserResponseDto> = error("NOT_USED")
    override suspend fun logout(): Response<Unit> = logoutResponse.also { logoutCalls += 1 }
    override suspend fun logoutAll(): Response<Unit> = error("NOT_USED")
    override suspend fun changePassword(request: com.example.account_book.network.model.v5.ChangePasswordRequestDto): Response<AuthTokenResponseDto> = error("NOT_USED")
}

private fun String.toResponseBody() = toResponseBody("application/json".toMediaType())
