package com.example.account_book.acceptance

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.account_book.auth.AccessSession
import com.example.account_book.auth.TokenCoordinator
import com.example.account_book.auth.requireCanonicalUserId
import com.example.account_book.data.user.CategoryType
import com.example.account_book.data.user.UserDatabaseInstrumentationRuntime
import com.example.account_book.data.user.UserDatabaseManager
import com.example.account_book.data.user.UserSyncState
import com.example.account_book.di.PersonalBookRuntime
import com.example.account_book.di.UserSessionComponent
import com.example.account_book.domain.budget.BudgetDraft
import com.example.account_book.domain.money.MoneyCents
import com.example.account_book.domain.transaction.NewTransaction
import com.example.account_book.network.client.ApiClientFactory
import com.example.account_book.network.model.v5.AuthTokenResponseDto
import com.example.account_book.network.model.v5.LoginRequestDto
import com.example.account_book.network.model.v5.RegisterRequestDto
import com.example.account_book.network.model.v5.VerifyEmailRequestDto
import com.example.account_book.security.RefreshCredential
import com.example.account_book.security.RefreshCredentialStore
import com.example.account_book.sync.PullAuthenticationState
import com.example.account_book.sync.SyncTrigger
import com.example.account_book.ui.business.PersonalBookRoot
import com.example.account_book.ui.sync.SyncUiEvent
import com.example.account_book.ui.sync.SyncUiState
import com.example.account_book.ui.theme.AccountBookTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.time.LocalDate
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class Bug10RealBackendDeviceTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun deviceAKeepsTheOpenUiAndPullsDeviceBTransactionAndBudget() = runBlocking {
        val arguments = realArguments()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val email = sharedEmail(arguments.runId)
        val password = runtimePassword(arguments.runId)
        RealDeviceClient(arguments.backendOrigin).use { client ->
            val registered = client.clients.publicAuthApi.register(
                RegisterRequestDto("bug10${arguments.runId.take(20)}", email, password, null),
            )
            assertEquals(201, registered.code())
            val registeredUserId = requireNotNull(registered.body()).id.also(::requireCanonicalUserId)
            val verificationCode = fixtureCode(arguments.fixtureOrigin, "verification", arguments.runId)
            val verified = client.clients.publicAuthApi.verifyEmail(
                VerifyEmailRequestDto(
                    email,
                    verificationCode,
                    deviceId(arguments.runId, "a"),
                    "BUG-10 device A",
                ),
            )
            assertEquals(200, verified.code())
            val tokens = requireNotNull(verified.body())
            assertEquals(registeredUserId, tokens.user.id)
            publish(tokens, client.tokens, client.credentials)

            val local = openLocal(
                installationId = UUID.nameUUIDFromBytes("bug10-a-install-${arguments.runId}".toByteArray()).toString(),
                canonicalUserId = registeredUserId,
                client = client,
            )
            try {
                assertEquals(registeredUserId, local.component.canonicalOwner())
                assertEquals(registeredUserId, local.component.databaseHandle().userId)
                assertTrue(local.runtime.transactions.list().isEmpty())
                assertTrue(local.runtime.budgets.list().isEmpty())

                compose.setContent {
                    AccountBookTheme(dynamicColor = false) { PersonalBookRoot(local.runtime) }
                }
                awaitCycle(local.runtime, SyncTrigger.AUTHENTICATED)
                compose.onNodeWithText("账目").performClick()
                assertFalse(hasText(transactionRemark(arguments.runId)))
                compose.onNodeWithText("预算").performClick()
                assertFalse(hasText(BUDGET_ROW_TEXT))

                coordination(arguments.fixtureOrigin, "a-ready", arguments.runId, "POST")
                coordination(arguments.fixtureOrigin, "b-complete", arguments.runId, "GET")

                val serverTransactions = requireNotNull(client.clients.businessApi.getTransactions().body())
                    .filter { it.remark == transactionRemark(arguments.runId) }
                val serverBudgets = requireNotNull(client.clients.businessApi.getBudgets().body())
                    .filter { it.categoryCode == CATEGORY_CODE }
                assertEquals(1, serverTransactions.size)
                assertEquals(1, serverBudgets.size)

                val completed = async(start = CoroutineStart.UNDISPATCHED) {
                    withTimeout(20_000L) { local.runtime.sync.events.first { it is SyncUiEvent.Completed } }
                }
                awaitCycle(local.runtime, SyncTrigger.FOREGROUND)
                assertTrue(completed.await() is SyncUiEvent.Completed)
                val roomTransactions = local.runtime.transactions.list()
                    .filter { it.remark == transactionRemark(arguments.runId) }
                val roomBudgets = local.runtime.budgets.list().filter { it.categoryCode == CATEGORY_CODE }
                assertEquals(1, roomTransactions.size)
                assertEquals(1, roomBudgets.size)
                assertEquals(serverTransactions.single().version, roomTransactions.single().serverVersion)
                assertEquals(serverBudgets.single().version, roomBudgets.single().serverVersion)
                assertSame(UserSyncState.SYNCED, roomTransactions.single().syncState)
                assertSame(UserSyncState.SYNCED, roomBudgets.single().syncState)

                compose.onNodeWithText("账目").performClick()
                assertTrue(waitForText(transactionRemark(arguments.runId)))
                compose.onNodeWithText("预算").performClick()
                assertTrue(waitForText(BUDGET_ROW_TEXT))
                val authentication = requireNotNull(client.tokens.authorizationSnapshot())
                println(
                    "BUG10_REAL_DEVICE_A serverTransactions=${serverTransactions.size} " +
                        "serverBudgets=${serverBudgets.size} roomTransactions=${roomTransactions.size} " +
                        "roomBudgets=${roomBudgets.size} transactionUi=true budgetUi=true completed=true " +
                        "canonicalOwnerMatches=${authentication.canonicalUserId == local.component.canonicalOwner()} " +
                        "databaseOwnerMatches=${local.component.databaseHandle().userId == local.component.canonicalOwner()} " +
                        "generationMatches=${authentication.generation > 0}",
                )
            } finally {
                local.closeAndRemoveTestOwnedDatabase()
            }
        }
    }

    @Test
    fun deviceBUploadsTransactionAndBudgetThroughRepositoryOutboxAndLocalWriteSync() = runBlocking {
        val arguments = realArguments()
        val email = sharedEmail(arguments.runId)
        val password = runtimePassword(arguments.runId)
        RealDeviceClient(arguments.backendOrigin).use { client ->
            val login = client.clients.publicAuthApi.login(
                LoginRequestDto(email, password, deviceId(arguments.runId, "b"), "BUG-10 device B"),
            )
            assertEquals(200, login.code())
            val tokens = requireNotNull(login.body())
            val canonicalUserId = tokens.user.id.also(::requireCanonicalUserId)
            publish(tokens, client.tokens, client.credentials)
            val writer = openLocal(
                installationId = UUID.nameUUIDFromBytes("bug10-b-writer-${arguments.runId}".toByteArray()).toString(),
                canonicalUserId = canonicalUserId,
                client = client,
            )
            try {
                assertTrue(writer.runtime.transactions.list().isEmpty())
                assertTrue(writer.runtime.budgets.list().isEmpty())
                awaitCycle(writer.runtime, SyncTrigger.AUTHENTICATED)
                val category = writer.runtime.categories.allForDisplay().single { it.code == CATEGORY_CODE }
                writer.runtime.transactions.create(
                    NewTransaction(
                        amount = MoneyCents.fromCents(TRANSACTION_CENTS),
                        categoryCode = category.code,
                        type = CategoryType.EXPENSE,
                        remark = transactionRemark(arguments.runId),
                        merchant = null,
                        occurredOn = LocalDate.of(2026, 9, 2),
                    ),
                )
                writer.runtime.budgets.create(BudgetDraft(categoryCode = category.code, limitCents = BUDGET_CENTS))
                assertEquals(2, writer.component.databaseHandle().database().syncOperations().findAllBySequence().size)
                awaitCycle(writer.runtime, SyncTrigger.LOCAL_WRITE)
                val writerTransactions = writer.runtime.transactions.list()
                    .filter { it.remark == transactionRemark(arguments.runId) }
                val writerBudgets = writer.runtime.budgets.list().filter { it.categoryCode == CATEGORY_CODE }
                assertEquals(1, writerTransactions.size)
                assertEquals(1, writerBudgets.size)
                assertSame(UserSyncState.SYNCED, writerTransactions.single().syncState)
                assertSame(UserSyncState.SYNCED, writerBudgets.single().syncState)
                assertTrue(writer.component.databaseHandle().database().syncOperations().findAllBySequence().isEmpty())
                val serverTransactions = requireNotNull(client.clients.businessApi.getTransactions().body())
                    .filter { it.remark == transactionRemark(arguments.runId) }
                val serverBudgets = requireNotNull(client.clients.businessApi.getBudgets().body())
                    .filter { it.categoryCode == CATEGORY_CODE }
                assertEquals(1, serverTransactions.size)
                assertEquals(1, serverBudgets.size)
                println(
                    "BUG10_REAL_DEVICE_B_UPLOAD serverTransactions=${serverTransactions.size} " +
                        "serverBudgets=${serverBudgets.size} writerRoomTransactions=${writerTransactions.size} " +
                        "writerRoomBudgets=${writerBudgets.size} outboxEmpty=true localWriteSuccess=true",
                )
            } finally {
                writer.closeAndRemoveTestOwnedDatabase()
            }
        }
    }

    @Test
    fun deviceBWithFreshLocalDatabasePullsBothEntitiesOnAuthentication() = runBlocking {
        val arguments = realArguments()
        val email = sharedEmail(arguments.runId)
        val password = runtimePassword(arguments.runId)
        RealDeviceClient(arguments.backendOrigin).use { client ->
            val login = client.clients.publicAuthApi.login(
                LoginRequestDto(email, password, deviceId(arguments.runId, "b"), "BUG-10 device B"),
            )
            assertEquals(200, login.code())
            val tokens = requireNotNull(login.body())
            val canonicalUserId = tokens.user.id.also(::requireCanonicalUserId)
            publish(tokens, client.tokens, client.credentials)
            val serverTransactions = requireNotNull(client.clients.businessApi.getTransactions().body())
                .filter { it.remark == transactionRemark(arguments.runId) }
            val serverBudgets = requireNotNull(client.clients.businessApi.getBudgets().body())
                .filter { it.categoryCode == CATEGORY_CODE }
            assertEquals(1, serverTransactions.size)
            assertEquals(1, serverBudgets.size)

            val reader = openLocal(
                installationId = UUID.nameUUIDFromBytes("bug10-b-reader-${arguments.runId}".toByteArray()).toString(),
                canonicalUserId = canonicalUserId,
                client = client,
            )
            try {
                assertTrue("Fresh test-owned user Room must not contain a Transaction snapshot", reader.runtime.transactions.list().isEmpty())
                assertTrue("Fresh test-owned user Room must not contain a Budget snapshot", reader.runtime.budgets.list().isEmpty())
                compose.setContent {
                    AccountBookTheme(dynamicColor = false) { PersonalBookRoot(reader.runtime) }
                }
                val completed = async(start = CoroutineStart.UNDISPATCHED) {
                    withTimeout(20_000L) { reader.runtime.sync.events.first { it is SyncUiEvent.Completed } }
                }
                awaitCycle(reader.runtime, SyncTrigger.AUTHENTICATED)
                assertTrue(completed.await() is SyncUiEvent.Completed)
                println("BUG10_REAL_DEVICE_B_STAGE authenticatedPullCompleted=true")
                val readerTransactions = reader.runtime.transactions.list()
                    .filter { it.remark == transactionRemark(arguments.runId) }
                val readerBudgets = reader.runtime.budgets.list().filter { it.categoryCode == CATEGORY_CODE }
                assertEquals(1, readerTransactions.size)
                assertEquals(1, readerBudgets.size)
                assertEquals(serverTransactions.single().version, readerTransactions.single().serverVersion)
                assertEquals(serverBudgets.single().version, readerBudgets.single().serverVersion)
                println("BUG10_REAL_DEVICE_B_STAGE roomTransaction=true roomBudget=true")
                compose.onNodeWithText("账目").performClick()
                assertTrue("Fresh login Transaction must be visible", waitForText(transactionRemark(arguments.runId)))
                compose.onNodeWithText("预算").performClick()
                assertTrue("Fresh login Budget must be visible", waitForText(BUDGET_ROW_TEXT))
                val authentication = requireNotNull(client.tokens.authorizationSnapshot())
                println(
                    "BUG10_REAL_DEVICE_B serverTransactions=${serverTransactions.size} " +
                        "serverBudgets=${serverBudgets.size} repositoryOutboxUploadPreviouslyVerified=true " +
                        "freshRoomBeforeTransactions=0 freshRoomBeforeBudgets=0 " +
                        "freshRoomTransactions=${readerTransactions.size} freshRoomBudgets=${readerBudgets.size} " +
                        "transactionUi=true budgetUi=true completed=true " +
                        "canonicalOwnerMatches=${authentication.canonicalUserId == reader.component.canonicalOwner()} " +
                        "databaseOwnerMatches=${reader.component.databaseHandle().userId == reader.component.canonicalOwner()} " +
                        "generationMatches=${authentication.generation > 0}",
                )
                coordination(arguments.fixtureOrigin, "b-complete", arguments.runId, "POST")
            } finally {
                reader.closeAndRemoveTestOwnedDatabase()
            }
        }
    }

    private suspend fun openLocal(
        installationId: String,
        canonicalUserId: String,
        client: RealDeviceClient,
    ): LocalRuntime {
        val databaseRuntime = UserDatabaseManager.createForInstrumentation(
            InstrumentationRegistry.getInstrumentation().targetContext,
            installationId,
        )
        val handle = databaseRuntime.manager.open(canonicalUserId)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val component = UserSessionComponent(canonicalUserId, handle, scope)
        val runtime = component.personalBookRuntime(
            businessApi = client.clients.businessApi,
            currentAuthentication = {
                client.tokens.authorizationSnapshot()?.let {
                    PullAuthenticationState(it.canonicalUserId, it.generation)
                }
            },
            isOnline = { true },
            onReauthenticationRequired = {},
        )
        assertEquals(canonicalUserId, runtime.canonicalOwner)
        assertSame(handle, component.databaseHandle())
        return LocalRuntime(canonicalUserId, databaseRuntime, component, scope, runtime)
    }

    private suspend fun awaitCycle(runtime: PersonalBookRuntime, trigger: SyncTrigger) {
        runtime.sync.request(trigger)
        withTimeout(20_000L) { runtime.sync.state.first { it === SyncUiState.Syncing } }
        val terminal = withTimeout(30_000L) {
            runtime.sync.state.first { it !== SyncUiState.Syncing }
        }
        assertSame(SyncUiState.Success, terminal)
    }

    private fun waitForText(text: String): Boolean = runCatching {
        compose.waitUntil(timeoutMillis = 10_000L) { hasText(text) }
    }.isSuccess

    private fun hasText(text: String): Boolean =
        compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    private fun realArguments(): RealArguments {
        val arguments = InstrumentationRegistry.getArguments()
        val runId = arguments.getString("task25RunId")
        val backendOrigin = arguments.getString("task25BackendOrigin")
        val fixtureOrigin = arguments.getString("task25FixtureOrigin")
        assumeTrue(
            "BUG-10 real backend acceptance requires the explicit isolated harness",
            !runId.isNullOrBlank() && !backendOrigin.isNullOrBlank() && !fixtureOrigin.isNullOrBlank(),
        )
        requireNotNull(runId)
        requireNotNull(backendOrigin)
        requireNotNull(fixtureOrigin)
        require(RUN_ID.matches(runId))
        return RealArguments(runId, backendOrigin, fixtureOrigin)
    }

    private fun fixtureCode(origin: String, type: String, runId: String): String =
        requestText(origin, "$type/$runId", "GET", 20_000).also { assertTrue(CODE.matches(it)) }

    private fun coordination(origin: String, action: String, runId: String, method: String) {
        assertEquals("", requestText(origin, "bug10/$action/$runId", method, 120_000))
    }

    private fun requestText(origin: String, path: String, method: String, readTimeout: Int): String {
        val connection = URL("${origin.trimEnd('/')}/$path").openConnection() as HttpURLConnection
        return try {
            connection.connectTimeout = 5_000
            connection.readTimeout = readTimeout
            connection.requestMethod = method
            if (method == "POST") {
                connection.doOutput = true
                connection.setFixedLengthStreamingMode(0)
                connection.outputStream.use { }
            }
            assertTrue(connection.responseCode in 200..299)
            connection.inputStream.bufferedReader(Charsets.US_ASCII).use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    private fun publish(response: AuthTokenResponseDto, tokens: TokenCoordinator, credentials: Bug10CredentialStore) {
        requireCanonicalUserId(response.user.id)
        val refreshToken = response.refreshToken.toByteArray(Charsets.UTF_8)
        try {
            credentials.save(response.user.id, refreshToken)
        } finally {
            refreshToken.fill(0)
        }
        tokens.replaceSession(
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

    private fun sharedEmail(runId: String) = "task25-$runId@example.com"
    private fun deviceId(runId: String, role: String) =
        UUID.nameUUIDFromBytes("bug10-device-$role-$runId".toByteArray()).toString()
    private fun transactionRemark(runId: String) = "bug10-$runId"
    private fun runtimePassword(runId: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest("$runId:bug10".toByteArray())
        return "B10!" + digest.take(12).joinToString("") { byte -> "%02x".format(byte) }
    }

    private data class RealArguments(val runId: String, val backendOrigin: String, val fixtureOrigin: String)

    private data class LocalRuntime(
        val canonicalUserId: String,
        val databaseRuntime: UserDatabaseInstrumentationRuntime,
        val component: UserSessionComponent,
        val scope: CoroutineScope,
        val runtime: PersonalBookRuntime,
    ) {
        suspend fun closeAndRemoveTestOwnedDatabase() {
            component.blockNewReferencesAndAwaitScope()
            scope.cancel()
            databaseRuntime.manager.close()
            component.clearReferences()
            databaseRuntime.clearInstrumentationResources(setOf(canonicalUserId))
        }
    }

    private companion object {
        val RUN_ID = Regex("[0-9a-f]{20}")
        val CODE = Regex("[0-9]{6}")
        const val CATEGORY_CODE = "expense.food"
        const val TRANSACTION_CENTS = 12_345L
        const val BUDGET_CENTS = 54_321L
        const val BUDGET_ROW_TEXT = "¥0.00 / ¥543.21"
    }
}

private class RealDeviceClient(origin: String) : AutoCloseable {
    val credentials = Bug10CredentialStore()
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
}

private class Bug10CredentialStore : RefreshCredentialStore, AutoCloseable {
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
}
