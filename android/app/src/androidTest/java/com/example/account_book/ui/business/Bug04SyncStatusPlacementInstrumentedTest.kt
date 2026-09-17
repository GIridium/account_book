package com.example.account_book.ui.business

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.account_book.data.user.SyncAttemptState
import com.example.account_book.data.user.SyncEntityType
import com.example.account_book.data.user.SyncOperationStatus
import com.example.account_book.data.user.SyncOperationType
import com.example.account_book.data.user.UserDatabaseInstrumentationRuntime
import com.example.account_book.data.user.UserDatabaseManager
import com.example.account_book.data.user.entity.SyncOperationEntity
import com.example.account_book.di.UserSessionComponent
import com.example.account_book.network.api.BusinessApi
import com.example.account_book.network.model.v5.CategoryResponseDto
import com.example.account_book.sync.PullAuthenticationState
import com.example.account_book.ui.sync.SyncUiState
import com.example.account_book.ui.theme.AccountBookTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import retrofit2.Response
import java.lang.reflect.Proxy
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class Bug04SyncStatusPlacementInstrumentedTest {
    @get:Rule
    val compose = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private var databaseRuntime: UserDatabaseInstrumentationRuntime? = null
    private var component: UserSessionComponent? = null

    @After
    fun cleanTestOwnedResources() {
        runBlocking {
            component?.blockNewReferencesAndAwaitScope()
            databaseRuntime?.manager?.close()
            component?.clearReferences()
            databaseRuntime?.clearInstrumentationResources(setOf(USER_ID))
        }
    }

    @Test
    fun persistentSyncProblemIsVisibleOnlyOnHomeWhileProfileKeepsItsFixedSettingsEntry() {
        runBlocking {
            val runtime = UserDatabaseManager.createForInstrumentation(context, INSTALLATION_ID)
            databaseRuntime = runtime
            val handle = runtime.manager.open(USER_ID)
            val session = UserSessionComponent(USER_ID, handle, CoroutineScope(SupervisorJob() + Dispatchers.Default))
            component = session
            val personal = session.personalBookRuntime(
                businessApi = emptyCatalogApi(),
                currentAuthentication = { PullAuthenticationState(USER_ID, GENERATION) },
                isOnline = { true },
                onReauthenticationRequired = {},
            )
            handle.database().syncOperations().insert(persistentFailure())
            personal.sync.refreshPersistentState()
            withTimeout(10_000L) {
                personal.sync.state.first { it is SyncUiState.Failed && it.hasPersistentIssue }
            }

            compose.setContent {
                AccountBookTheme(dynamicColor = false) { PersonalBookRoot(personal) }
            }
            compose.onNodeWithText("数据更新失败，请重试").assertIsDisplayed()
            compose.onNodeWithText("查看数据更新问题").assertIsDisplayed()

            compose.onNodeWithText("账目").performClick()
            val transactionPageProblemCount = compose.onAllNodesWithText("数据更新失败，请重试").fetchSemanticsNodes().size
            println("BUG04_RED transactionPageProblemCount=$transactionPageProblemCount")
            compose.onAllNodesWithText("数据更新失败，请重试").assertCountEquals(0)

            compose.onNodeWithText("我的").performClick()
            compose.onNodeWithText("数据更新问题").assertIsDisplayed()
        }
    }

    private fun emptyCatalogApi(): BusinessApi = Proxy.newProxyInstance(
        BusinessApi::class.java.classLoader,
        arrayOf(BusinessApi::class.java),
    ) { _, method, _ ->
        when (method.name) {
            "getCategories" -> Response.success(emptyList<CategoryResponseDto>())
            else -> error("UNEXPECTED_API_${method.name}")
        }
    } as BusinessApi

    private fun persistentFailure() = SyncOperationEntity(
        operationId = UUID.fromString("00000000-0000-4000-8000-000000004041"),
        entityType = SyncEntityType.TRANSACTION,
        entityLocalId = "00000000-0000-4000-8000-000000004042",
        knownRemoteId = 4_042L,
        categoryCode = null,
        operationType = SyncOperationType.UPDATE,
        mutationId = UUID.fromString("00000000-0000-4000-8000-000000004043"),
        expectedVersion = 1L,
        normalizedTargetState = "bug04-persistent-failure",
        attemptState = SyncAttemptState.MAY_HAVE_BEEN_SENT,
        status = SyncOperationStatus.PERMANENT_FAILURE,
        retryCount = 1,
        nextAttemptAt = null,
        lastErrorCategory = "CONTROLLED",
        safeErrorCategory = "CONTROLLED",
        deleteWasConfirmedSynced = false,
        deleteRemoteIdEvidence = null,
    )

    private companion object {
        const val USER_ID = "930004"
        const val GENERATION = 30L
        const val INSTALLATION_ID = "00000000-0000-4000-8000-000000000704"
    }
}
