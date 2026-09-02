package com.example.account_book.acceptance

import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.account_book.auth.AccessSession
import com.example.account_book.auth.TokenCoordinator
import com.example.account_book.auth.requireCanonicalUserId
import com.example.account_book.data.user.UserDatabaseManager
import com.example.account_book.di.AndroidBuildEnvironment
import com.example.account_book.di.DebugBackendOriginSelector
import com.example.account_book.network.client.ApiClientFactory
import com.example.account_book.network.model.v5.ChangePasswordRequestDto
import com.example.account_book.network.model.v5.CreateTransactionRequestDto
import com.example.account_book.network.model.v5.ForgotPasswordRequestDto
import com.example.account_book.network.model.v5.LoginRequestDto
import com.example.account_book.network.model.v5.RefreshRequestDto
import com.example.account_book.network.model.v5.RegisterRequestDto
import com.example.account_book.network.model.v5.ResendVerificationRequestDto
import com.example.account_book.network.model.v5.ResetPasswordRequestDto
import com.example.account_book.network.model.v5.SetBudgetRequestDto
import com.example.account_book.network.model.v5.UpdateTransactionRequestDto
import com.example.account_book.network.model.v5.VerifyEmailRequestDto
import com.example.account_book.security.RefreshCredential
import com.example.account_book.security.RefreshCredentialStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class EndToEndDeviceTest {
    @Test
    fun realBackendRegistrationRefreshDatabaseGateAndBusinessCrud() = runBlocking {
        val arguments = InstrumentationRegistry.getArguments()
        val runId = arguments.getString("task25RunId")
        val backendOrigin = arguments.getString("task25BackendOrigin")
        val fixtureOrigin = arguments.getString("task25FixtureOrigin")
        assumeTrue(
            "Real backend E2E requires the explicit Task 25 harness",
            !runId.isNullOrBlank() && !backendOrigin.isNullOrBlank() && !fixtureOrigin.isNullOrBlank(),
        )
        requireNotNull(runId)
        requireNotNull(backendOrigin)
        requireNotNull(fixtureOrigin)
        require(RUN_ID.matches(runId))

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val email = "task25-$runId@example.com"
        val unverifiedEmail = "task25-$runId-pending@example.com"
        val username = "t25${runId.take(20)}"
        val password = runtimePassword(runId, "initial")
        val changedPassword = runtimePassword(runId, "changed")
        val resetPassword = runtimePassword(runId, "reset")
        val installationId = UUID.nameUUIDFromBytes("task25-install-$runId".toByteArray()).toString()
        val deviceId = UUID.nameUUIDFromBytes("task25-device-$runId".toByteArray()).toString()
        val credentialStore = InMemoryCredentialStore()
        val tokenCoordinator = TokenCoordinator()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val clients = ApiClientFactory(
            isDebuggable = true,
            releaseHttpsOrigins = emptySet(),
            tokenCoordinator = tokenCoordinator,
            credentialStore = credentialStore,
            refreshScope = scope,
        ).create(backendOrigin)
        var runtime: com.example.account_book.data.user.UserDatabaseInstrumentationRuntime? = null
        var canonicalUserId: String? = null
        val legacy = context.getDatabasePath("account_book_db")
        val legacyBefore = legacy.takeIf { it.exists() }?.let { Triple(it.length(), it.lastModified(), sha256(it)) }

        try {
            val registered = clients.publicAuthApi.register(
                RegisterRequestDto(username, email, password, null),
            )
            assertEquals(201, registered.code())
            val registeredUser = requireNotNull(registered.body())
            requireCanonicalUserId(registeredUser.id)

            val pendingRegistration = clients.publicAuthApi.register(
                RegisterRequestDto("${username}p", unverifiedEmail, password, null),
            )
            assertEquals(201, pendingRegistration.code())
            assertEquals(
                401,
                clients.publicAuthApi.login(
                    LoginRequestDto(unverifiedEmail, password, deviceId, "Task 25 device"),
                ).code(),
            )
            assertEquals(
                202,
                clients.publicAuthApi.resendVerification(ResendVerificationRequestDto(unverifiedEmail)).code(),
            )

            val verificationCode = fixtureCode(fixtureOrigin, "verification", runId)
            val verified = clients.publicAuthApi.verifyEmail(
                VerifyEmailRequestDto(email, verificationCode, deviceId, "Task 25 device"),
            )
            assertEquals(200, verified.code())
            val firstTokens = requireNotNull(verified.body())
            assertEquals(registeredUser.id, firstTokens.user.id)
            val authenticatedUserId = firstTokens.user.id.also(::requireCanonicalUserId)
            canonicalUserId = authenticatedUserId
            publish(firstTokens, tokenCoordinator, credentialStore)

            val me = clients.protectedAuthApi.me()
            assertEquals(200, me.code())
            assertEquals(authenticatedUserId, me.body()?.id)

            val refreshed = clients.refreshApi.refresh(RefreshRequestDto(firstTokens.refreshToken))
            assertEquals(200, refreshed.code())
            val refreshedTokens = requireNotNull(refreshed.body())
            assertEquals(authenticatedUserId, refreshedTokens.user.id)
            assertNotEquals(firstTokens.refreshToken, refreshedTokens.refreshToken)
            publish(refreshedTokens, tokenCoordinator, credentialStore)

            runtime = UserDatabaseManager.createForInstrumentation(context, installationId)
            val firstLocation = runtime.location(authenticatedUserId)
            val firstHandle = runtime.manager.open(authenticatedUserId)
            assertEquals(authenticatedUserId, firstHandle.userId)
            runtime.manager.close()
            val reopened = runtime.manager.open(authenticatedUserId)
            assertEquals(authenticatedUserId, reopened.userId)
            assertEquals(firstLocation, runtime.location(authenticatedUserId))

            val categories = clients.businessApi.getCategories()
            assertEquals(200, categories.code())
            val category = requireNotNull(categories.body()).first { it.type == "EXPENSE" }

            val clientTransactionId = UUID.randomUUID()
            val createMutation = UUID.randomUUID()
            val created = clients.businessApi.createTransaction(
                CreateTransactionRequestDto(
                    bookKey = "personal",
                    clientTransactionId = clientTransactionId,
                    mutationId = createMutation,
                    amountCents = 12_345L,
                    categoryCode = category.code,
                    remark = null,
                    merchant = null,
                    date = "2026-08-29",
                ),
            )
            assertEquals(201, created.code())
            val createdTransaction = requireNotNull(created.body())
            assertEquals(clientTransactionId, createdTransaction.clientTransactionId)
            assertEquals(12_345L, createdTransaction.amountCents)

            val updateMutation = UUID.randomUUID()
            val updated = clients.businessApi.updateTransaction(
                createdTransaction.id,
                UpdateTransactionRequestDto(
                    bookKey = "personal",
                    mutationId = updateMutation,
                    expectedVersion = createdTransaction.version,
                    amountCents = 23_456L,
                    categoryCode = category.code,
                    remark = null,
                    merchant = null,
                    date = "2026-08-29",
                ),
            )
            assertEquals(200, updated.code())
            val updatedTransaction = requireNotNull(updated.body())
            assertEquals(23_456L, updatedTransaction.amountCents)
            assertEquals(200, clients.businessApi.getTransaction(updatedTransaction.id).code())
            assertEquals(
                204,
                clients.businessApi.deleteTransaction(
                    updatedTransaction.id,
                    "personal",
                    UUID.randomUUID(),
                    updatedTransaction.version,
                ).code(),
            )

            val budgetMutation = UUID.randomUUID()
            val budget = clients.businessApi.setBudget(
                SetBudgetRequestDto("personal", category.code, 50_000L, budgetMutation, 0L),
            )
            assertEquals(200, budget.code())
            val createdBudget = requireNotNull(budget.body())
            assertTrue(requireNotNull(clients.businessApi.getBudgets().body()).any { it.categoryCode == category.code })
            val deleteMutation = UUID.randomUUID()
            val discardedDeleteResponse = clients.businessApi.deleteBudget(
                category.code,
                "personal",
                deleteMutation,
                createdBudget.version,
            )
            assertEquals(200, discardedDeleteResponse.code())
            assertTrue(requireNotNull(clients.businessApi.getBudgets().body()).none { it.categoryCode == category.code })
            val frozenRetry = clients.businessApi.deleteBudget(
                category.code,
                "personal",
                deleteMutation,
                createdBudget.version,
            )
            assertEquals(404, frozenRetry.code())
            frozenRetry.errorBody()?.close()
            assertTrue(requireNotNull(clients.businessApi.getBudgets().body()).none { it.categoryCode == category.code })

            assertEquals(202, clients.publicAuthApi.forgotPassword(ForgotPasswordRequestDto(email)).code())
            val resetCode = fixtureCode(fixtureOrigin, "reset", runId)
            assertEquals(
                204,
                clients.publicAuthApi.resetPassword(ResetPasswordRequestDto(email, resetCode, resetPassword)).code(),
            )
            val oldPasswordLogin = clients.publicAuthApi.login(
                LoginRequestDto(email, password, deviceId, "Task 25 device"),
            )
            assertEquals(401, oldPasswordLogin.code())
            oldPasswordLogin.errorBody()?.close()
            val loggedIn = clients.publicAuthApi.login(
                LoginRequestDto(email, resetPassword, deviceId, "Task 25 device"),
            )
            assertEquals(200, loggedIn.code())
            val loginTokens = requireNotNull(loggedIn.body())
            assertEquals(authenticatedUserId, loginTokens.user.id)
            publish(loginTokens, tokenCoordinator, credentialStore)

            val changed = clients.protectedAuthApi.changePassword(
                ChangePasswordRequestDto(resetPassword, changedPassword),
            )
            assertEquals(200, changed.code())
            val changedTokens = requireNotNull(changed.body())
            assertEquals(authenticatedUserId, changedTokens.user.id)
            publish(changedTokens, tokenCoordinator, credentialStore)
            assertEquals(204, clients.protectedAuthApi.logout().code())

            val relogin = clients.publicAuthApi.login(
                LoginRequestDto(email, changedPassword, deviceId, "Task 25 device"),
            )
            assertEquals(200, relogin.code())
            publish(requireNotNull(relogin.body()), tokenCoordinator, credentialStore)
            assertEquals(204, clients.protectedAuthApi.logoutAll().code())
        } finally {
            runtime?.clearInstrumentationResources(canonicalUserId?.let(::setOf).orEmpty())
            clients.close()
            scope.cancel()
            credentialStore.close()
        }

        val legacyAfter = legacy.takeIf { it.exists() }?.let { Triple(it.length(), it.lastModified(), sha256(it)) }
        assertEquals(legacyBefore?.first, legacyAfter?.first)
        assertEquals(legacyBefore?.second, legacyAfter?.second)
        if (legacyBefore != null && legacyAfter != null) assertTrue(legacyBefore.third.contentEquals(legacyAfter.third))
    }

    @Test
    fun sharedAccountEmulatorCreatesTheConflictBaseline() = runBlocking {
        val arguments = realHarnessArguments()
        DeviceClientFixture(arguments.backendOrigin).use { fixture ->
            val email = sharedEmail(arguments.runId)
            val password = runtimePassword(arguments.runId, "shared")
            val registered = fixture.clients.publicAuthApi.register(
                RegisterRequestDto(
                    username = "t25shared${arguments.runId.take(14)}",
                    email = email,
                    password = password,
                    nickname = null,
                ),
            )
            assertEquals(201, registered.code())
            val verificationCode = fixtureCode(arguments.fixtureOrigin, "verification", arguments.runId)
            val verified = fixture.clients.publicAuthApi.verifyEmail(
                VerifyEmailRequestDto(
                    email = email,
                    code = verificationCode,
                    deviceId = sharedDeviceId(arguments.runId, "emulator"),
                    deviceName = "Task 25 emulator",
                ),
            )
            assertEquals(200, verified.code())
            publish(requireNotNull(verified.body()), fixture.tokens, fixture.credentials)
            val category = requireNotNull(fixture.clients.businessApi.getCategories().body())
                .first { it.type == "EXPENSE" }
            val created = fixture.clients.businessApi.createTransaction(
                CreateTransactionRequestDto(
                    bookKey = "personal",
                    clientTransactionId = sharedTransactionId(arguments.runId),
                    mutationId = UUID.nameUUIDFromBytes("task25-shared-create-${arguments.runId}".toByteArray()),
                    amountCents = 11_100L,
                    categoryCode = category.code,
                    remark = null,
                    merchant = null,
                    date = "2026-08-29",
                ),
            )
            assertEquals(201, created.code())
            assertEquals(sharedTransactionId(arguments.runId), created.body()?.clientTransactionId)
        }
    }

    @Test
    fun sharedAccountPhysicalDeviceAdvancesTheServerVersion() = runBlocking {
        val arguments = realHarnessArguments()
        DeviceClientFixture(arguments.backendOrigin).use { fixture ->
            val login = fixture.clients.publicAuthApi.login(
                LoginRequestDto(
                    identifier = sharedEmail(arguments.runId),
                    password = runtimePassword(arguments.runId, "shared"),
                    deviceId = sharedDeviceId(arguments.runId, "physical"),
                    deviceName = "Task 25 physical",
                ),
            )
            assertEquals(200, login.code())
            publish(requireNotNull(login.body()), fixture.tokens, fixture.credentials)
            val current = requireNotNull(fixture.clients.businessApi.getTransactions().body())
                .single { it.clientTransactionId == sharedTransactionId(arguments.runId) }
            val updated = fixture.clients.businessApi.updateTransaction(
                current.id,
                UpdateTransactionRequestDto(
                    bookKey = "personal",
                    mutationId = UUID.nameUUIDFromBytes("task25-shared-physical-${arguments.runId}".toByteArray()),
                    expectedVersion = current.version,
                    amountCents = 22_200L,
                    categoryCode = current.categoryCode,
                    remark = null,
                    merchant = null,
                    date = current.date,
                ),
            )
            assertEquals(200, updated.code())
            assertTrue(requireNotNull(updated.body()).version > current.version)
        }
    }

    @Test
    fun sharedAccountEmulatorObserves409AndUsesTheVerifiedCurrentVersion() = runBlocking {
        val arguments = realHarnessArguments()
        DeviceClientFixture(arguments.backendOrigin).use { fixture ->
            val login = fixture.clients.publicAuthApi.login(
                LoginRequestDto(
                    identifier = sharedEmail(arguments.runId),
                    password = runtimePassword(arguments.runId, "shared"),
                    deviceId = sharedDeviceId(arguments.runId, "emulator"),
                    deviceName = "Task 25 emulator",
                ),
            )
            assertEquals(200, login.code())
            publish(requireNotNull(login.body()), fixture.tokens, fixture.credentials)
            val current = requireNotNull(fixture.clients.businessApi.getTransactions().body())
                .single { it.clientTransactionId == sharedTransactionId(arguments.runId) }
            assertTrue(current.version > 0L)
            val stale = fixture.clients.businessApi.updateTransaction(
                current.id,
                UpdateTransactionRequestDto(
                    bookKey = "personal",
                    mutationId = UUID.nameUUIDFromBytes("task25-shared-stale-${arguments.runId}".toByteArray()),
                    expectedVersion = current.version - 1L,
                    amountCents = 33_300L,
                    categoryCode = current.categoryCode,
                    remark = null,
                    merchant = null,
                    date = current.date,
                ),
            )
            assertEquals(409, stale.code())
            stale.errorBody()?.close()

            val verifiedCurrent = fixture.clients.businessApi.getTransaction(current.id)
            assertEquals(200, verifiedCurrent.code())
            val server = requireNotNull(verifiedCurrent.body())
            val resolved = fixture.clients.businessApi.updateTransaction(
                server.id,
                UpdateTransactionRequestDto(
                    bookKey = "personal",
                    mutationId = UUID.nameUUIDFromBytes("task25-shared-resolve-${arguments.runId}".toByteArray()),
                    expectedVersion = server.version,
                    amountCents = 33_300L,
                    categoryCode = server.categoryCode,
                    remark = null,
                    merchant = null,
                    date = server.date,
                ),
            )
            assertEquals(200, resolved.code())
            assertEquals(33_300L, resolved.body()?.amountCents)
        }
    }

    @Test
    fun backendCanonicalDecimalIdentityCanCrossTheAndroidAuthenticationBoundary() {
        val accepted = runCatching {
            AccessSession.create(
                canonicalUserId = "123",
                accessToken = "task25-controlled-access",
                generation = 0L,
                sessionId = "00000000-0000-4000-8000-000000000901",
                accessTokenExpiresInSeconds = 900L,
                refreshTokenExpiresInSeconds = 2_592_000L,
            )
        }

        assertTrue("Backend canonical decimal user identity must be accepted", accepted.isSuccess)
    }

    @Test
    fun emulatorDebugUsesTheApprovedEmulatorOrigin() {
        val environment = buildEnvironment(
            fingerprint = "google/sdk_gphone64_x86_64/emu64:35/test-keys",
            model = "sdk_gphone64_x86_64",
            product = "sdk_gphone64_x86_64",
            hardware = "ranchu",
        )

        assertEquals(
            "http://10.0.2.2:8080/",
            DebugBackendOriginSelector.select(isDebuggable = true, environment),
        )
    }

    @Test
    fun physicalDebugDefaultsToTheApprovedDeviceLoopbackOrigin() {
        val environment = buildEnvironment(
            fingerprint = "vendor/device/product:12/release-keys",
            model = "Physical Device",
            product = "product",
            hardware = "physical-hardware",
        )

        assertEquals(
            "http://127.0.0.1:8080/",
            DebugBackendOriginSelector.select(isDebuggable = true, environment),
        )
    }

    @Test
    fun releaseStillRequiresAnExplicitApprovedHttpsOrigin() {
        assertThrows(IllegalStateException::class.java) {
            DebugBackendOriginSelector.select(isDebuggable = false, buildEnvironment())
        }
    }

    private fun buildEnvironment(
        fingerprint: String = "vendor/device/product:12/release-keys",
        model: String = "Physical Device",
        manufacturer: String = "Vendor",
        brand: String = "vendor",
        device: String = "device",
        product: String = "product",
        hardware: String = "physical-hardware",
    ) = AndroidBuildEnvironment(
        fingerprint = fingerprint,
        model = model,
        manufacturer = manufacturer,
        brand = brand,
        device = device,
        product = product,
        hardware = hardware,
    )

    private fun realHarnessArguments(): RealHarnessArguments {
        val arguments = InstrumentationRegistry.getArguments()
        val runId = arguments.getString("task25RunId")
        val backendOrigin = arguments.getString("task25BackendOrigin")
        val fixtureOrigin = arguments.getString("task25FixtureOrigin")
        assumeTrue(
            "Real backend E2E requires the explicit Task 25 harness",
            !runId.isNullOrBlank() && !backendOrigin.isNullOrBlank() && !fixtureOrigin.isNullOrBlank(),
        )
        requireNotNull(runId)
        requireNotNull(backendOrigin)
        requireNotNull(fixtureOrigin)
        require(RUN_ID.matches(runId))
        return RealHarnessArguments(runId, backendOrigin, fixtureOrigin)
    }

    private fun sharedEmail(runId: String): String = "task25-$runId@example.com"

    private fun sharedDeviceId(runId: String, role: String): String =
        UUID.nameUUIDFromBytes("task25-shared-$role-$runId".toByteArray()).toString()

    private fun sharedTransactionId(runId: String): UUID =
        UUID.nameUUIDFromBytes("task25-shared-transaction-$runId".toByteArray())

    private fun publish(
        response: com.example.account_book.network.model.v5.AuthTokenResponseDto,
        tokenCoordinator: TokenCoordinator,
        credentialStore: InMemoryCredentialStore,
    ) {
        requireCanonicalUserId(response.user.id)
        val refreshToken = response.refreshToken.toByteArray(Charsets.UTF_8)
        try {
            credentialStore.save(response.user.id, refreshToken)
        } finally {
            refreshToken.fill(0)
        }
        tokenCoordinator.replaceSession(
            AccessSession.create(
                canonicalUserId = response.user.id,
                accessToken = response.accessToken,
                generation = 0L,
                sessionId = response.sessionId.toString(),
                accessTokenExpiresInSeconds = response.accessTokenExpiresInSeconds,
                refreshTokenExpiresInSeconds = response.refreshTokenExpiresInSeconds,
            ),
        )
    }

    private fun fixtureCode(origin: String, type: String, runId: String): String {
        val connection = URL("${origin.trimEnd('/')}/$type/$runId").openConnection() as HttpURLConnection
        return try {
            connection.connectTimeout = 5_000
            connection.readTimeout = 20_000
            connection.requestMethod = "GET"
            assertEquals(200, connection.responseCode)
            connection.inputStream.bufferedReader(Charsets.US_ASCII).use { it.readText() }.also { code ->
                assertTrue(CODE.matches(code))
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun runtimePassword(runId: String, purpose: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest("$runId:$purpose".toByteArray())
        return "T25!" + digest.take(12).joinToString("") { byte -> "%02x".format(byte) }
    }

    private fun sha256(file: java.io.File): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(file.readBytes())

    private companion object {
        val RUN_ID = Regex("[0-9a-f]{20}")
        val CODE = Regex("[0-9]{6}")
    }

    private data class RealHarnessArguments(
        val runId: String,
        val backendOrigin: String,
        val fixtureOrigin: String,
    )
}

private class DeviceClientFixture(origin: String) : AutoCloseable {
    val credentials = InMemoryCredentialStore()
    val tokens = TokenCoordinator()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val clients = ApiClientFactory(
        isDebuggable = true,
        releaseHttpsOrigins = emptySet(),
        tokenCoordinator = tokens,
        credentialStore = credentials,
        refreshScope = scope,
    ).create(origin)

    override fun close() {
        clients.close()
        scope.cancel()
        credentials.close()
    }

    override fun toString(): String = "DeviceClientFixture(redacted)"
}

private class InMemoryCredentialStore : RefreshCredentialStore, AutoCloseable {
    private var owner: String? = null
    private var token: ByteArray? = null

    @Synchronized
    fun save(userId: String, refreshToken: ByteArray) {
        requireCanonicalUserId(userId)
        token?.fill(0)
        owner = userId
        token = refreshToken.copyOf()
    }

    @Synchronized
    override fun readCurrentCredential(): RefreshCredential? =
        token?.let { RefreshCredential.create(requireNotNull(owner), it) }

    @Synchronized
    override fun read(expectedUserId: String): RefreshCredential? =
        if (owner == expectedUserId) readCurrentCredential() else null

    @Synchronized
    override fun compareAndRotate(
        expectedUserId: String,
        expectedRefreshToken: ByteArray,
        newRefreshToken: ByteArray,
    ): Boolean {
        val current = token ?: return false
        if (owner != expectedUserId || !MessageDigest.isEqual(current, expectedRefreshToken)) return false
        save(expectedUserId, newRefreshToken)
        return true
    }

    @Synchronized
    override fun invalidateIfMatches(expectedUserId: String, expectedRefreshToken: ByteArray): Boolean {
        val current = token ?: return false
        if (owner != expectedUserId || !MessageDigest.isEqual(current, expectedRefreshToken)) return false
        close()
        return true
    }

    @Synchronized
    override fun close() {
        token?.fill(0)
        token = null
        owner = null
    }

    override fun toString(): String = "InMemoryCredentialStore(redacted)"
}
