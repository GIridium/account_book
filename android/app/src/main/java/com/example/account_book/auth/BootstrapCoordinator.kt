package com.example.account_book.auth

import com.example.account_book.network.client.SessionRefreshRecovery
import com.example.account_book.security.RefreshCredentialStore

internal class BootstrapCoordinator(
    private val credentialStore: RefreshCredentialStore,
    private val connectivityObserver: ConnectivityObserver,
    private val refreshRecovery: SessionRefreshRecovery,
    private val authCoordinator: AuthCoordinator,
) {
    suspend fun bootstrap() {
        val credential = try {
            credentialStore.readCurrentCredential()
        } catch (_: Exception) {
            authCoordinator.fatalLocalDataError()
            return
        }
        if (credential == null) {
            authCoordinator.signOut()
            return
        }

        credential.use { currentCredential ->
            val attempt = try {
                authCoordinator.beginRestoringSession(currentCredential.userId)
            } catch (_: Exception) {
                authCoordinator.fatalLocalDataError()
                return
            }
            if (!connectivityObserver.isOnline()) {
                authCoordinator.lockOffline(attempt)
                return
            }

            val result = try {
                refreshRecovery.recover(
                    credential = currentCredential,
                    preserveCredentialOnTransportFailure = true,
                ) { refreshedSession ->
                    authCoordinator.completeRecovery(attempt, refreshedSession)
                }
            } catch (_: Exception) {
                authCoordinator.lockOffline(attempt)
                return
            }
            when (result) {
                is RefreshRecovered -> Unit
                ReauthenticationRequired -> authCoordinator.failReauthentication(attempt)
                is RefreshTemporarilyUnavailable -> authCoordinator.lockOffline(attempt)
            }
        }
    }

    override fun toString(): String = "BootstrapCoordinator(redacted)"
}
