package com.example.account_book.auth

internal sealed interface RefreshRecoveryResult

internal class RefreshRecovered(
    val snapshot: AuthorizationSnapshot,
) : RefreshRecoveryResult {
    override fun toString(): String = "RefreshRecovered(redacted)"
}

internal data object ReauthenticationRequired : RefreshRecoveryResult {
    override fun toString(): String = "ReauthenticationRequired(redacted)"
}

internal class RefreshTemporarilyUnavailable(
    val retryAfterSeconds: Long?,
) : RefreshRecoveryResult {
    override fun toString(): String = "RefreshTemporarilyUnavailable(redacted)"
}
