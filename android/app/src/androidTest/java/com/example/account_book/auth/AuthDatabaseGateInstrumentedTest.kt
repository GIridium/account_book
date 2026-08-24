package com.example.account_book.auth

import androidx.activity.compose.setContent
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.account_book.MainActivity
import com.example.account_book.data.user.DatabaseLifecycleEvent
import com.example.account_book.data.user.UserDatabaseManager
import com.example.account_book.ui.auth.AuthStateRoot
import com.example.account_book.ui.maintenance.MaintenanceScreen
import com.example.account_book.ui.theme.AccountBookTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AuthDatabaseGateInstrumentedTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun matchingAuthenticationAloneOpensOneTestDatabaseAndAccountSwitchRevokesStaleHandle() = runBlocking {
        val events = mutableListOf<DatabaseLifecycleEvent>()
        val context = composeRule.activity.applicationContext
        val runtime = UserDatabaseManager.createForInstrumentation(
            context = context,
            installationIdentity = INSTALLATION_ID,
            lifecycleObserver = { events += it },
        )
        val tokens = TokenCoordinator()
        val coordinator = AuthCoordinator(tokens, runtime.manager)
        val locationA = runtime.location(USER_A)
        val locationB = runtime.location(USER_B)
        assertFalse(locationA.databaseFile.exists())
        assertFalse(locationB.databaseFile.exists())
        assertEquals(0, coordinator.activeHandleCountForTest())

        try {
            val attemptA = coordinator.beginRestoringSession(USER_A)
            assertFalse(locationA.databaseFile.exists())
            assertNull(coordinator.completeRecovery(attemptA, session(USER_B, ACCESS_B)))
            assertFalse(locationA.databaseFile.exists())
            assertEquals(0, coordinator.activeHandleCountForTest())

            val replacementAttemptA = coordinator.beginRestoringSession(USER_A)
            assertTrue(coordinator.completeRecovery(replacementAttemptA, session(USER_A, ACCESS_A)) != null)
            assertEquals(1, coordinator.activeHandleCountForTest())
            val componentA = requireNotNull(coordinator.currentComponentForTest())
            val handleA = componentA.databaseHandle()
            assertEquals(1, handleA.database().books().findAll().size)

            val attemptB = coordinator.beginRestoringSession(USER_B)
            assertFalse(handleA.isActive())
            assertEquals("USER_DATABASE_HANDLE_REVOKED", runCatching { handleA.database() }.exceptionOrNull()?.message)
            assertEquals(0, coordinator.activeHandleCountForTest())
            assertTrue(coordinator.completeRecovery(attemptB, session(USER_B, ACCESS_B)) != null)
            assertEquals(1, coordinator.activeHandleCountForTest())
            assertEquals(1, requireNotNull(coordinator.currentComponentForTest()).databaseHandle().database().books().findAll().size)

            assertEquals(
                listOf(
                    DatabaseLifecycleEvent.DATABASE_OPENING,
                    DatabaseLifecycleEvent.HANDLE_PUBLISHED,
                    DatabaseLifecycleEvent.HANDLE_REVOKED,
                    DatabaseLifecycleEvent.DATABASE_CLOSED,
                    DatabaseLifecycleEvent.FACTORY_PASSPHRASE_CLEARED,
                    DatabaseLifecycleEvent.REFERENCES_CLEARED,
                    DatabaseLifecycleEvent.DATABASE_OPENING,
                    DatabaseLifecycleEvent.HANDLE_PUBLISHED,
                ),
                events,
            )
        } finally {
            runtime.clearInstrumentationResources(setOf(USER_A, USER_B))
        }
        assertFalse(locationA.databaseFile.exists())
        assertFalse(locationB.databaseFile.exists())
    }

    @Test
    fun authenticatedRootShowsOnlyThePreparingPlaceholder() {
        val state = kotlinx.coroutines.flow.MutableStateFlow<AuthState>(Authenticated)
        composeRule.activityRule.scenario.onActivity { activity ->
            activity.setContent {
                AccountBookTheme(dynamicColor = false) {
                    AuthStateRoot(state = state, signedOutContent = { MaintenanceScreen() })
                }
            }
        }

        composeRule.onNodeWithText("账本组件准备中").assertIsDisplayed()
        listOf("首页", "账本管理", "预算", "AI", "共享账本", "添加账本", "分类").forEach { forbidden ->
            composeRule.onAllNodesWithText(forbidden, substring = true).assertCountEquals(0)
        }
        composeRule.onAllNodes(hasClickAction()).assertCountEquals(0)
    }

    private fun session(userId: String, accessToken: String): AccessSession = AccessSession.create(
        canonicalUserId = userId,
        accessToken = accessToken,
        generation = 0,
        sessionId = if (userId == USER_A) SESSION_A else SESSION_B,
        accessTokenExpiresInSeconds = 900,
        refreshTokenExpiresInSeconds = 2_592_000,
    )

    private companion object {
        const val INSTALLATION_ID = "00000000-0000-4000-8000-000000000270"
        const val USER_A = "00000000-0000-4000-8000-000000000271"
        const val USER_B = "00000000-0000-4000-8000-000000000272"
        const val SESSION_A = "00000000-0000-4000-8000-000000000273"
        const val SESSION_B = "00000000-0000-4000-8000-000000000274"
        const val ACCESS_A = "task15-instrumentation-access-a"
        const val ACCESS_B = "task15-instrumentation-access-b"
    }
}
