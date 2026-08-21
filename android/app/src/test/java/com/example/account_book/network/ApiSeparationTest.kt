package com.example.account_book.network

import com.example.account_book.auth.AccessSession
import com.example.account_book.auth.TokenCoordinator
import com.example.account_book.network.api.BusinessApi
import com.example.account_book.network.api.ProtectedAuthApi
import com.example.account_book.network.api.PublicAuthApi
import com.example.account_book.network.api.RefreshApi
import com.example.account_book.network.client.ApiClientFactory
import com.example.account_book.network.client.ControlledApiClients
import com.example.account_book.network.model.v5.ChangePasswordRequestDto
import com.example.account_book.network.model.v5.ForgotPasswordRequestDto
import com.example.account_book.network.model.v5.LoginRequestDto
import com.example.account_book.network.model.v5.RefreshRequestDto
import com.example.account_book.network.model.v5.RegisterRequestDto
import com.example.account_book.network.model.v5.ResendVerificationRequestDto
import com.example.account_book.network.model.v5.ResetPasswordRequestDto
import com.example.account_book.network.model.v5.AuthTokenResponseDto
import com.example.account_book.network.model.v5.GenericAcceptedResponseDto
import com.example.account_book.network.model.v5.UserResponseDto
import com.example.account_book.network.model.v5.VerifyEmailRequestDto
import com.example.account_book.security.RefreshCredential
import com.example.account_book.security.RefreshCredentialStore
import com.google.gson.JsonParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import okhttp3.Authenticator
import okhttp3.Request
import okhttp3.logging.HttpLoggingInterceptor
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.http.Header
import retrofit2.http.Url
import java.net.InetAddress
import java.util.concurrent.TimeUnit

class ApiSeparationTest {
    private lateinit var server: MockWebServer

    @Before
    fun startServer() {
        server = MockWebServer()
        server.start(InetAddress.getByName("127.0.0.1"), LOOPBACK_PORT)
    }

    @After
    fun stopServer() {
        server.shutdown()
    }

    @Test
    fun clientsAreIndependentFiniteAndHaveNoAutomaticRecoveryOrLogging() {
        val clients = clients(accessToken = "header.payload.signature")

        assertNotSame(clients.publicAuthClient, clients.authorizedClient)
        assertNotSame(clients.publicAuthClient, clients.refreshClient)
        assertNotSame(clients.authorizedClient, clients.refreshClient)
        listOf(clients.publicAuthClient, clients.authorizedClient, clients.refreshClient).forEach { client ->
            assertFalse(client.followRedirects)
            assertFalse(client.followSslRedirects)
            assertFalse(client.retryOnConnectionFailure)
            assertTrue(client.connectTimeoutMillis in 1..MAX_TIMEOUT_MILLIS)
            assertTrue(client.readTimeoutMillis in 1..MAX_TIMEOUT_MILLIS)
            assertTrue(client.writeTimeoutMillis in 1..MAX_TIMEOUT_MILLIS)
            assertTrue(client.callTimeoutMillis in 1..MAX_TIMEOUT_MILLIS)
            assertTrue(client.interceptors.none { it is HttpLoggingInterceptor })
            assertTrue(client.networkInterceptors.none { it is HttpLoggingInterceptor })
        }
        assertSame(Authenticator.NONE, clients.publicAuthClient.authenticator)
        assertSame(Authenticator.NONE, clients.refreshClient.authenticator)
        assertFalse(clients.authorizedClient.authenticator === Authenticator.NONE)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun apiInterfacesExposeOnlyFixedPathsAndNoAuthorizationEscapeHatches() {
        val apiTypes = listOf(
            PublicAuthApi::class.java,
            ProtectedAuthApi::class.java,
            RefreshApi::class.java,
            BusinessApi::class.java,
        )

        apiTypes.flatMap { it.declaredMethods.toList() }.forEach { method ->
            assertTrue(method.annotations.none { it is Url })
            assertTrue(method.parameterAnnotations.flatten().none { it is Url })
            assertTrue(
                method.parameterAnnotations.flatten().filterIsInstance<Header>()
                    .none { it.value.equals("Authorization", ignoreCase = true) },
            )
            assertTrue(method.parameterTypes.none { it == Request::class.java })
        }
        assertEquals(6, PublicAuthApi::class.java.declaredMethods.size)
        assertEquals(4, ProtectedAuthApi::class.java.declaredMethods.size)
        assertEquals(1, RefreshApi::class.java.declaredMethods.size)
        assertEquals(9, BusinessApi::class.java.declaredMethods.size)

        assertEquals(setOf("username", "email", "password", "nickname"), fieldsOf(RegisterRequestDto::class.java))
        assertEquals(setOf("email", "code", "deviceId", "deviceName"), fieldsOf(VerifyEmailRequestDto::class.java))
        assertEquals(setOf("email"), fieldsOf(ResendVerificationRequestDto::class.java))
        assertEquals(setOf("identifier", "password", "deviceId", "deviceName"), fieldsOf(LoginRequestDto::class.java))
        assertEquals(setOf("email"), fieldsOf(ForgotPasswordRequestDto::class.java))
        assertEquals(setOf("email", "code", "newPassword"), fieldsOf(ResetPasswordRequestDto::class.java))
        assertEquals(setOf("currentPassword", "newPassword"), fieldsOf(ChangePasswordRequestDto::class.java))
        assertEquals(setOf("refreshToken"), fieldsOf(RefreshRequestDto::class.java))
        assertEquals(
            setOf("id", "username", "email", "nickname", "accountStatus", "emailVerifiedAt"),
            fieldsOf(UserResponseDto::class.java),
        )
        assertEquals(
            setOf(
                "tokenType",
                "accessToken",
                "accessTokenExpiresInSeconds",
                "refreshToken",
                "refreshTokenExpiresInSeconds",
                "sessionId",
                "user",
            ),
            fieldsOf(AuthTokenResponseDto::class.java),
        )
        assertEquals(setOf("message"), fieldsOf(GenericAcceptedResponseDto::class.java))
    }

    @Test
    fun publicAuthContractsUseExactMethodsPathsBodiesStatusesAndNeverBearer() = runBlocking {
        val clients = clients(accessToken = "must.not.reach.public")
        enqueueJson(201, USER_RESPONSE)
        enqueueJson(200, AUTH_RESPONSE)
        enqueueJson(202, ACCEPTED_RESPONSE)
        enqueueJson(200, AUTH_RESPONSE)
        enqueueJson(202, ACCEPTED_RESPONSE)
        server.enqueue(MockResponse().setResponseCode(204))

        val register = clients.publicAuthApi.register(RegisterRequestDto("user", "user@example.invalid", "pw", "nick"))
        val verify = clients.publicAuthApi.verifyEmail(VerifyEmailRequestDto("user@example.invalid", "123456", "device-id", "device"))
        val resend = clients.publicAuthApi.resendVerification(ResendVerificationRequestDto("user@example.invalid"))
        val login = clients.publicAuthApi.login(LoginRequestDto("user", "pw", "device-id", "device"))
        val forgot = clients.publicAuthApi.forgotPassword(ForgotPasswordRequestDto("user@example.invalid"))
        val reset = clients.publicAuthApi.resetPassword(ResetPasswordRequestDto("user@example.invalid", "123456", "new-pw"))

        assertEquals(201, register.code())
        assertEquals("user", register.body()?.username)
        assertEquals(200, verify.code())
        assertEquals("access-value", verify.body()?.accessToken)
        assertEquals(202, resend.code())
        assertEquals("accepted", resend.body()?.message)
        assertEquals(200, login.code())
        assertEquals("00000000-0000-4000-8000-000000000002", login.body()?.sessionId.toString())
        assertEquals(202, forgot.code())
        assertEquals("accepted", forgot.body()?.message)
        assertEquals(204, reset.code())
        assertEquals(null, reset.body())

        val expected = listOf(
            Triple("POST", "/api/auth/register", setOf("username", "email", "password", "nickname")),
            Triple("POST", "/api/auth/verify-email", setOf("email", "code", "deviceId", "deviceName")),
            Triple("POST", "/api/auth/resend-verification", setOf("email")),
            Triple("POST", "/api/auth/login", setOf("identifier", "password", "deviceId", "deviceName")),
            Triple("POST", "/api/auth/forgot-password", setOf("email")),
            Triple("POST", "/api/auth/reset-password", setOf("email", "code", "newPassword")),
        )
        expected.forEach { (method, path, bodyFields) ->
            val request = checkNotNull(server.takeRequest(1, TimeUnit.SECONDS)) { "Missing $path request" }
            assertEquals(method, request.method)
            assertEquals(path, request.path)
            assertEquals(null, request.getHeader("Authorization"))
            assertEquals(bodyFields, JsonParser.parseString(request.body.readUtf8()).asJsonObject.keySet())
        }
    }

    @Test
    fun protectedAuthContractsUseAuthorizedClientAndExactBackendStatuses() = runBlocking {
        val token = "header.payload.signature"
        val clients = clients(accessToken = token)
        enqueueJson(200, USER_RESPONSE)
        server.enqueue(MockResponse().setResponseCode(204))
        server.enqueue(MockResponse().setResponseCode(204))
        enqueueJson(200, AUTH_RESPONSE)

        val me = clients.protectedAuthApi.me()
        val logout = clients.protectedAuthApi.logout()
        val logoutAll = clients.protectedAuthApi.logoutAll()
        val changed = clients.protectedAuthApi.changePassword(ChangePasswordRequestDto("old-pw", "new-pw"))
        assertEquals(200, me.code())
        assertEquals("user", me.body()?.username)
        assertEquals(204, logout.code())
        assertEquals(null, logout.body())
        assertEquals(204, logoutAll.code())
        assertEquals(null, logoutAll.body())
        assertEquals(200, changed.code())
        assertEquals("access-value", changed.body()?.accessToken)

        val expected = listOf(
            "GET" to "/api/auth/me",
            "POST" to "/api/auth/logout",
            "POST" to "/api/auth/logout-all",
            "POST" to "/api/auth/change-password",
        )
        expected.forEach { (method, path) ->
            val request = checkNotNull(server.takeRequest(1, TimeUnit.SECONDS)) { "Missing $path request" }
            assertEquals(method, request.method)
            assertEquals(path, request.path)
            assertEquals("Bearer " + token, request.getHeader("Authorization"))
        }
    }

    @Test
    fun refreshContractIsIndependentAndNeverCarriesBearer() = runBlocking {
        val clients = clients(accessToken = "must.not.reach.refresh")
        enqueueJson(200, AUTH_RESPONSE)

        val response = clients.refreshApi.refresh(RefreshRequestDto("refresh-value"))

        assertEquals(200, response.code())
        assertEquals("refresh-value", response.body()?.refreshToken)
        val request = checkNotNull(server.takeRequest(1, TimeUnit.SECONDS)) { "Missing refresh request" }
        assertEquals("POST", request.method)
        assertEquals("/api/auth/refresh", request.path)
        assertEquals(null, request.getHeader("Authorization"))
        assertEquals(setOf("refreshToken"), JsonParser.parseString(request.body.readUtf8()).asJsonObject.keySet())
    }

    @Test
    fun authorizedRequestWithoutTokenFailsBeforeNetwork() {
        val clients = clients(accessToken = null)
        val failure = runCatching { runBlocking { clients.protectedAuthApi.me() } }.exceptionOrNull()

        assertEquals("ACCESS_TOKEN_REQUIRED", failure?.message)
        assertEquals(0, server.requestCount)
    }

    private fun clients(accessToken: String?) = controlledTestClients(accessToken)

    private fun enqueueJson(status: Int, body: String) {
        server.enqueue(
            MockResponse()
                .setResponseCode(status)
                .setHeader("Content-Type", "application/json")
                .setBody(body),
        )
    }

    private fun fieldsOf(type: Class<*>): Set<String> = type.declaredFields
        .filterNot { it.isSynthetic || it.name.startsWith('$') }
        .mapTo(mutableSetOf()) { it.name }

    private companion object {
        const val LOOPBACK_PORT = 8080
        const val BASE_ORIGIN = "http://127.0.0.1:8080/"
        const val MAX_TIMEOUT_MILLIS = 60_000
        const val USER_RESPONSE = """{"id":"00000000-0000-4000-8000-000000000001","username":"user","email":"user@example.invalid","nickname":null,"accountStatus":"ACTIVE","emailVerifiedAt":"2026-08-12T00:00:00Z"}"""
        const val AUTH_RESPONSE = """{"tokenType":"Bearer","accessToken":"access-value","accessTokenExpiresInSeconds":900,"refreshToken":"refresh-value","refreshTokenExpiresInSeconds":2592000,"sessionId":"00000000-0000-4000-8000-000000000002","user":$USER_RESPONSE}"""
        const val ACCEPTED_RESPONSE = """{"message":"accepted"}"""
    }
}

internal fun controlledTestClients(accessToken: String?): ControlledApiClients {
    val coordinator = TokenCoordinator()
    if (accessToken != null) {
        coordinator.replaceSession(
            AccessSession.create(
                canonicalUserId = "00000000-0000-4000-8000-000000000131",
                accessToken = accessToken,
                generation = 0,
                sessionId = "00000000-0000-4000-8000-000000000132",
                accessTokenExpiresInSeconds = 900,
                refreshTokenExpiresInSeconds = 2_592_000,
            ),
        )
    }
    return ApiClientFactory(
        isDebuggable = true,
        releaseHttpsOrigins = emptySet(),
        tokenCoordinator = coordinator,
        credentialStore = EmptyRefreshCredentialStore,
        refreshScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    ).create("http://127.0.0.1:8080/")
}

private data object EmptyRefreshCredentialStore : RefreshCredentialStore {
    override fun read(expectedUserId: String): RefreshCredential? = null

    override fun compareAndRotate(
        expectedUserId: String,
        expectedRefreshToken: ByteArray,
        newRefreshToken: ByteArray,
    ): Boolean = false

    override fun invalidateIfOwnedBy(expectedUserId: String): Boolean = false
}
