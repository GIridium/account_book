package com.example.account_book.auth

import com.example.account_book.data.user.UserDatabaseManager
import com.example.account_book.di.UserSessionComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class RecoveryAttempt internal constructor(
    internal val sequence: Long,
) {
    override fun toString(): String = "RecoveryAttempt(redacted)"
}

internal class AuthCoordinator(
    private val tokenCoordinator: TokenCoordinator,
    private val databaseManager: UserDatabaseManager,
    private val userScopeFactory: () -> CoroutineScope = {
        CoroutineScope(SupervisorJob() + Dispatchers.Default)
    },
) {
    private val mutex = Mutex()
    private val mutableState = MutableStateFlow<AuthState>(SignedOut)
    private var nextAttempt = 0L
    private var activeAttempt: ActiveAttempt? = null
    private var activeComponent: UserSessionComponent? = null

    val state: StateFlow<AuthState> = mutableState.asStateFlow()

    suspend fun beginRestoringSession(canonicalUserId: String): RecoveryAttempt = mutex.withLock {
        requireCanonicalUserId(canonicalUserId)
        teardownCurrentSessionLocked()
        nextAttempt = Math.addExact(nextAttempt, 1L)
        val attempt = RecoveryAttempt(nextAttempt)
        activeAttempt = ActiveAttempt(attempt.sequence, canonicalUserId)
        mutableState.value = RestoringSession
        attempt
    }

    suspend fun completeRecovery(
        attempt: RecoveryAttempt,
        session: AccessSession,
    ): AuthorizationSnapshot? = mutex.withLock {
        val expected = activeAttempt
        if (
            expected == null ||
            expected.sequence != attempt.sequence ||
            mutableState.value !== RestoringSession ||
            session.canonicalUserId != expected.canonicalUserId ||
            activeComponent != null ||
            databaseManager.activeHandleCountForTest() != 0
        ) {
            return@withLock null
        }

        try {
            val handle = databaseManager.open(expected.canonicalUserId)
            if (handle.userId != expected.canonicalUserId || !handle.isActive()) {
                databaseManager.close()
                mutableState.value = FatalLocalDataError
                activeAttempt = null
                return@withLock null
            }
            val component = UserSessionComponent(
                canonicalUserId = expected.canonicalUserId,
                databaseHandle = handle,
                scope = userScopeFactory(),
            )
            val snapshot = try {
                tokenCoordinator.replaceSession(session)
            } catch (_: Exception) {
                component.blockNewReferencesAndStopScope()
                databaseManager.close()
                component.clearReferences()
                mutableState.value = FatalLocalDataError
                activeAttempt = null
                return@withLock null
            }
            activeComponent = component
            activeAttempt = null
            mutableState.value = Authenticated
            snapshot
        } catch (_: Exception) {
            activeComponent?.blockNewReferencesAndStopScope()
            try {
                databaseManager.close()
            } catch (_: Exception) {
                // The state remains fatal and no exception detail is emitted.
            }
            activeComponent?.clearReferences()
            activeComponent = null
            activeAttempt = null
            mutableState.value = FatalLocalDataError
            null
        }
    }

    suspend fun lockOffline(attempt: RecoveryAttempt) = mutex.withLock {
        if (!matchesActiveAttempt(attempt)) return@withLock
        activeAttempt = null
        mutableState.value = LockedOffline
    }

    suspend fun failReauthentication(attempt: RecoveryAttempt) = mutex.withLock {
        if (!matchesActiveAttempt(attempt)) return@withLock
        activeAttempt = null
        mutableState.value = SignedOut
    }

    suspend fun fatalLocalDataError() = mutex.withLock {
        teardownCurrentSessionLocked()
        activeAttempt = null
        mutableState.value = FatalLocalDataError
    }

    suspend fun signOut() = mutex.withLock {
        teardownCurrentSessionLocked()
        activeAttempt = null
        mutableState.value = SignedOut
    }

    suspend fun beginRegistration() = transition(setOf(SignedOut), Registering)

    suspend fun awaitEmailVerification() = transition(setOf(Registering), AwaitingEmailVerification)

    suspend fun cancelRegistration() = transition(
        setOf(Registering, AwaitingEmailVerification),
        SignedOut,
    )

    suspend fun lockCurrentSession() = mutex.withLock {
        check(mutableState.value === Authenticated || mutableState.value === LockedOffline) {
            "INVALID_AUTH_TRANSITION"
        }
        teardownCurrentSessionLocked()
        activeAttempt = null
        mutableState.value = LockedOffline
    }

    internal suspend fun captureAccountBinding(): AccountSessionBinding = mutex.withLock {
        check(mutableState.value === Authenticated) { "ACCOUNT_SESSION_UNAVAILABLE" }
        val snapshot = checkNotNull(tokenCoordinator.authorizationSnapshot()) { "ACCOUNT_SESSION_UNAVAILABLE" }
        val component = checkNotNull(activeComponent) { "ACCOUNT_SESSION_UNAVAILABLE" }
        val handle = component.databaseHandle()
        check(component.ownerMatches(snapshot.canonicalUserId) && handle.userId == snapshot.canonicalUserId && handle.isActive()) {
            "ACCOUNT_SESSION_UNAVAILABLE"
        }
        AccountSessionBinding(snapshot.canonicalUserId, snapshot.generation, component)
    }

    internal suspend fun inspectAccountRisk(binding: AccountSessionBinding): LocalAccountRisk = mutex.withLock {
        val component = requireCurrentBindingLocked(binding, requireGeneration = true)
        val database = component.databaseHandle().database()
        val operations = database.syncOperations().findByBook("personal")
        val conflicts = database.conflicts().findByBook("personal")
        LocalAccountRisk(
            pendingOperations = operations.count { it.status == com.example.account_book.data.user.SyncOperationStatus.PENDING },
            persistentFailures = operations.count {
                it.status == com.example.account_book.data.user.SyncOperationStatus.RETRYABLE_FAILURE ||
                    it.status == com.example.account_book.data.user.SyncOperationStatus.PERMANENT_FAILURE
            },
            unresolvedConflicts = conflicts.count {
                it.resolutionStatus == com.example.account_book.data.user.ConflictResolutionStatus.UNRESOLVED
            },
            known = true,
        )
    }

    internal suspend fun exitIfCurrent(
        binding: AccountSessionBinding,
        target: LocalExitTarget,
    ): Boolean = mutex.withLock {
        if (!matchesCurrentBindingLocked(binding, requireGeneration = false)) return@withLock false
        teardownCurrentSessionLocked()
        activeAttempt = null
        mutableState.value = if (target === LocalExitTarget.LOCKED_OFFLINE) LockedOffline else SignedOut
        true
    }

    internal suspend fun exitLockedOfflineIfOwnedBy(
        canonicalUserId: String,
    ): Boolean = mutex.withLock {
        requireCanonicalUserId(canonicalUserId)
        if (mutableState.value !== LockedOffline || activeComponent != null) return@withLock false
        activeAttempt = null
        mutableState.value = SignedOut
        true
    }

    internal suspend fun deleteLocalDataIfCurrent(
        binding: AccountSessionBinding,
        expectedRisk: LocalAccountRisk,
    ): Boolean = mutex.withLock {
        if (!matchesCurrentBindingLocked(binding, requireGeneration = true)) return@withLock false
        val component = activeComponent ?: return@withLock false
        val database = component.databaseHandle().database()
        val operations = database.syncOperations().findByBook("personal")
        val conflicts = database.conflicts().findByBook("personal")
        val currentRisk = LocalAccountRisk(
            operations.count { it.status == com.example.account_book.data.user.SyncOperationStatus.PENDING },
            operations.count {
                it.status == com.example.account_book.data.user.SyncOperationStatus.RETRYABLE_FAILURE ||
                    it.status == com.example.account_book.data.user.SyncOperationStatus.PERMANENT_FAILURE
            },
            conflicts.count { it.resolutionStatus == com.example.account_book.data.user.ConflictResolutionStatus.UNRESOLVED },
            true,
        )
        if (currentRisk != expectedRisk) return@withLock false
        teardownCurrentSessionLocked()
        activeAttempt = null
        mutableState.value = LockedOffline
        try {
            databaseManager.deleteClosedUserData(binding.canonicalUserId)
            true
        } catch (_: Exception) {
            mutableState.value = FatalLocalDataError
            false
        }
    }

    internal suspend fun currentComponentForTest(): UserSessionComponent? = mutex.withLock {
        activeComponent
    }

    internal suspend fun <T> withAuthenticatedComponent(block: (UserSessionComponent) -> T): T = mutex.withLock {
        check(mutableState.value === Authenticated) { "AUTHENTICATED_COMPONENT_UNAVAILABLE" }
        val component = checkNotNull(activeComponent) { "AUTHENTICATED_COMPONENT_UNAVAILABLE" }
        val handle = component.databaseHandle()
        check(handle.isActive() && component.ownerMatches(handle.userId)) { "AUTHENTICATED_COMPONENT_UNAVAILABLE" }
        block(component)
    }

    internal fun activeHandleCountForTest(): Int = databaseManager.activeHandleCountForTest()

    private suspend fun transition(allowed: Set<AuthState>, target: AuthState) = mutex.withLock {
        check(mutableState.value in allowed) { "INVALID_AUTH_TRANSITION" }
        mutableState.value = target
    }

    private fun matchesActiveAttempt(attempt: RecoveryAttempt): Boolean =
        activeAttempt?.sequence == attempt.sequence && mutableState.value === RestoringSession

    private suspend fun teardownCurrentSessionLocked() {
        val component = activeComponent
        component?.blockNewReferencesAndAwaitScope()
        try {
            databaseManager.close()
        } finally {
            component?.clearReferences()
            activeComponent = null
            tokenCoordinator.authorizationSnapshot()?.let { current ->
                tokenCoordinator.clearIfCurrent(current.requestTag())
            }
        }
    }

    private fun matchesCurrentBindingLocked(binding: AccountSessionBinding, requireGeneration: Boolean): Boolean {
        if (mutableState.value !== Authenticated) return false
        val snapshot = tokenCoordinator.authorizationSnapshot() ?: return false
        val component = activeComponent ?: return false
        return snapshot.canonicalUserId == binding.canonicalUserId &&
            (!requireGeneration || snapshot.generation == binding.generation) &&
            component === binding.component &&
            component.ownerMatches(binding.canonicalUserId)
    }

    private fun requireCurrentBindingLocked(
        binding: AccountSessionBinding,
        requireGeneration: Boolean,
    ): UserSessionComponent {
        check(matchesCurrentBindingLocked(binding, requireGeneration)) { "ACCOUNT_SESSION_CHANGED" }
        return checkNotNull(activeComponent) { "ACCOUNT_SESSION_CHANGED" }
    }

    override fun toString(): String = "AuthCoordinator(redacted)"

    private class ActiveAttempt(
        val sequence: Long,
        val canonicalUserId: String,
    )
}
