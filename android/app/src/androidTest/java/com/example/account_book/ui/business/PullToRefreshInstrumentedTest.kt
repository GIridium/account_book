package com.example.account_book.ui.business

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.semantics.SemanticsProperties
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import com.example.account_book.di.PersonalBookRuntime
import com.example.account_book.sync.PullAuthenticationState
import com.example.account_book.ui.sync.SyncUiState
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.account_book.data.user.UserDatabaseInstrumentationRuntime
import com.example.account_book.data.user.UserDatabaseManager
import com.example.account_book.di.UserSessionComponent
import com.example.account_book.network.api.BusinessApi
import com.example.account_book.network.model.v5.CategoryResponseDto
import com.example.account_book.ui.theme.AccountBookTheme
import java.lang.reflect.Proxy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import retrofit2.Response

@RunWith(AndroidJUnit4::class)
class PullToRefreshInstrumentedTest {
    @get:Rule
    val compose = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var databaseRuntime: UserDatabaseInstrumentationRuntime
    private lateinit var component: UserSessionComponent
    private lateinit var runtime: PersonalBookRuntime
    private val pulls = AtomicInteger()
    private var gate: CountDownLatch? = null
    @Volatile private var failTransport = false
    @Volatile private var failCategories = false

    @After
    fun cleanup() = runBlocking {
        gate?.countDown()
        if (::component.isInitialized) {
            component.blockNewReferencesAndAwaitScope()
            component.clearReferences()
        }
        if (::databaseRuntime.isInitialized) databaseRuntime.clearInstrumentationResources(setOf(USER))
    }

    @Test
    fun allMainDestinationsExposeThePullRefreshEntry() {
        start()
        listOf("首页", "账目", "预算", "我的").forEachIndexed { index, destination ->
            if (index > 0) compose.onNodeWithText(destination, substring = false).performClick()
            assertRefreshEntry()
            swipe()
            try {
                compose.waitUntil(10_000) { pulls.get() == index + 1 }
                awaitRefreshIdle()
            } catch (failure: Throwable) {
                throw AssertionError("destination=$destination pulls=${pulls.get()} state=${runtime.sync.state.value}", failure)
            }
        }
    }

    @Test
    fun successfulCategoryRefreshWithCacheLeavesNoCategoryFailureOnAnyPage() {
        start()
        org.junit.Assert.assertEquals(listOf("expense.food"), runBlocking { runtime.categories.cached().categories.map { it.code } })
        listOf("首页", "账目", "预算", "我的").forEachIndexed { index, destination ->
            if (index > 0) compose.onNodeWithText(destination, substring = false).performClick()
            swipe()
            compose.waitUntil(10_000) { pulls.get() == index + 1 }
            awaitRefreshIdle()
            compose.onNodeWithText("分类暂时无法更新").assertDoesNotExist()
            compose.onNodeWithText("分类暂不可用", substring = true).assertDoesNotExist()
        }
    }

    @Test
    fun duplicateGestureJoinsFlightAndFailureStopsRefreshing() {
        gate = CountDownLatch(1)
        start()
        swipe()
        compose.waitUntil(10_000) { pulls.get() == 1 }
        swipe()
        org.junit.Assert.assertEquals(1, pulls.get())
        gate!!.countDown()
        awaitRefreshIdle()
        failTransport = true
        swipe()
        awaitRefreshIdle()
        compose.waitUntil(5_000) { compose.onAllNodes(androidx.compose.ui.test.hasText("暂时无法连接服务，请稍后下拉重试。")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("暂时无法连接服务，请稍后下拉重试。").assertIsDisplayed()
        failTransport = false
        swipe()
        compose.waitUntil(10_000) { pulls.get() == 3 && runtime.sync.state.value === SyncUiState.Success }
    }

    @Test
    fun categoryFailureHintExpiresKeepsCacheAndNextSwipeRecovers() {
        start()
        failCategories = true
        swipe()
        compose.waitUntil(10_000) { pulls.get() == 1 }
        awaitRefreshIdle()
        val hint = "暂时无法连接服务，请稍后下拉重试。"
        compose.onNodeWithText(hint).assertIsDisplayed()
        compose.onNodeWithText("分类暂时无法更新").assertDoesNotExist()
        org.junit.Assert.assertEquals(listOf("expense.food"), runBlocking { runtime.categories.cached().categories.map { it.code } })
        compose.waitUntil(10_000) {
            compose.onAllNodes(androidx.compose.ui.test.hasText(hint)).fetchSemanticsNodes().isEmpty()
        }
        compose.onNodeWithText("账目", substring = false).performClick()
        compose.onNodeWithText("分类暂时无法更新").assertDoesNotExist()
        failCategories = false
        swipe()
        compose.waitUntil(10_000) { pulls.get() == 2 }
        awaitRefreshIdle()
        compose.onNodeWithText(hint).assertDoesNotExist()
        compose.onNodeWithText("分类暂时无法更新").assertDoesNotExist()
        org.junit.Assert.assertEquals(listOf("expense.food"), runBlocking { runtime.categories.cached().categories.map { it.code } })
    }

    @Test
    fun startupFailureAndRoomReloadDoNotDuplicateWarningAndRefreshPreservesOtherErrors() {
        start()
        val model = com.example.account_book.ui.MainViewModel(runtime)
        failCategories = true
        compose.runOnIdle { model.start() }
        compose.waitUntil(10_000) { model.state.value.categoryState == com.example.account_book.data.user.CategoryRefreshState.STALE && !model.state.value.submitting }
        org.junit.Assert.assertNull(model.state.value.notice)
        compose.runOnIdle { model.reloadFromCurrentUserRoom() }
        compose.waitForIdle()
        org.junit.Assert.assertNull(model.state.value.notice)
        compose.runOnIdle { model.deleteTransaction(java.util.UUID.randomUUID(), 0) }
        compose.waitUntil(10_000) { model.state.value.notice == "操作未完成，请重试" }
        failCategories = false
        compose.runOnIdle { model.refresh() }
        compose.waitUntil(10_000) { !model.refreshing.value }
        org.junit.Assert.assertEquals(com.example.account_book.data.user.CategoryRefreshState.FRESH, model.state.value.categoryState)
        org.junit.Assert.assertEquals("操作未完成，请重试", model.state.value.notice)
        org.junit.Assert.assertNull(model.refreshNotice.value)
    }

    @Test
    fun offlineGestureShowsControlledFeedback() {
        start(online = false)
        swipe()
        compose.onNodeWithText("当前无网络，联网后将自动同步。").assertIsDisplayed()
        org.junit.Assert.assertEquals(0, pulls.get())
    }

    private fun awaitRefreshIdle() {
        compose.waitUntil(10_000) {
            compose.onNodeWithTag("main-pull-refresh").fetchSemanticsNode().config[SemanticsProperties.StateDescription] == "刷新空闲"
        }
        compose.waitForIdle()
    }

    private fun swipe() {
        compose.onNodeWithTag("main-pull-refresh").performTouchInput { swipeDown(startY = height * 0.12f, endY = height * 0.95f, durationMillis = 500) }
        compose.waitForIdle()
    }

    private fun start(online: Boolean = true) {
        val api = Proxy.newProxyInstance(
            BusinessApi::class.java.classLoader,
            arrayOf(BusinessApi::class.java),
        ) { _, method, _ ->
            if (method.name == "getCategories") {
                if (failCategories) Response.error<List<CategoryResponseDto>>(503, okhttp3.ResponseBody.create(null, ""))
                else Response.success(listOf(CategoryResponseDto("expense.food", "Food", "EXPENSE", null)))
            } else if (method.name == "getTransactions") {
                pulls.incrementAndGet()
                check(gate?.await(10, TimeUnit.SECONDS) != false)
                if (failTransport) Response.error<List<com.example.account_book.network.model.v5.TransactionResponseDto>>(
                    503, okhttp3.ResponseBody.create(null, ""),
                ) else Response.success(emptyList<com.example.account_book.network.model.v5.TransactionResponseDto>())
            } else if (method.name == "getBudgets") {
                Response.success(emptyList<com.example.account_book.network.model.v5.BudgetResponseDto>())
            } else {
                error("UNEXPECTED_API")
            }
        } as BusinessApi
        databaseRuntime = UserDatabaseManager.createForInstrumentation(context, INSTALL)
        val handle = runBlocking { databaseRuntime.manager.open(USER) }
        component = UserSessionComponent(USER, handle, CoroutineScope(SupervisorJob() + Dispatchers.Default))
        runtime = component.personalBookRuntime(api, { PullAuthenticationState(USER, 1L) }, { online }, {})

        compose.setContent {
            AccountBookTheme(dynamicColor = false) { PersonalBookRoot(runtime) }
        }

        compose.waitUntil(10_000) {
            runBlocking { runtime.categories.cached().categories.isNotEmpty() }
        }
        compose.waitForIdle()
    }

    private fun assertRefreshEntry() {
        compose.onNodeWithTag("main-pull-refresh").assertIsDisplayed()
    }

    private companion object {
        const val INSTALL = "00000000-0000-4000-8000-000000000322"
        const val USER = "2561802"
    }
}
