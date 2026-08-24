package com.example.account_book.auth

internal sealed interface AuthState

internal data object SignedOut : AuthState

internal data object Registering : AuthState

internal data object AwaitingEmailVerification : AuthState

internal data object RestoringSession : AuthState

internal data object LockedOffline : AuthState

internal data object Authenticated : AuthState

internal data object FatalLocalDataError : AuthState
