package com.example.account_book.auth

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

internal fun interface ConnectivityObserver {
    fun isOnline(): Boolean
}

internal const val NETWORK_STATE_PERMISSION_REQUIRED = "ACCESS_NETWORK_STATE_PERMISSION_REQUIRED"

internal fun NetworkCapabilities.hasValidatedInternet(): Boolean =
    hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
        hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)

internal fun readNetworkStateOrThrow(block: () -> Boolean): Boolean = try {
    block()
} catch (_: SecurityException) {
    networkStatePermissionConfigurationError()
}

internal fun networkStatePermissionConfigurationError(): Nothing =
    throw IllegalStateException(NETWORK_STATE_PERMISSION_REQUIRED)

internal class AndroidConnectivityObserver(
    context: Context,
) : ConnectivityObserver {
    private val connectivity = context.applicationContext
        .getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    override fun isOnline(): Boolean = readNetworkStateOrThrow {
        val network = connectivity.activeNetwork ?: return@readNetworkStateOrThrow false
        val capabilities = connectivity.getNetworkCapabilities(network)
            ?: return@readNetworkStateOrThrow false
        capabilities.hasValidatedInternet()
    }

    override fun toString(): String = "AndroidConnectivityObserver(redacted)"
}
