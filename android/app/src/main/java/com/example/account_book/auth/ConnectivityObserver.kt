package com.example.account_book.auth

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

internal fun interface ConnectivityObserver {
    fun isOnline(): Boolean
}

internal class AndroidConnectivityObserver(
    context: Context,
) : ConnectivityObserver {
    private val connectivity = context.applicationContext
        .getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    override fun isOnline(): Boolean = try {
        val network = connectivity.activeNetwork ?: return false
        val capabilities = connectivity.getNetworkCapabilities(network) ?: return false
        capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    } catch (_: SecurityException) {
        // The manifest is intentionally outside Task 15. An unknown state is resolved by the
        // refresh transport, whose failure path preserves the current credential.
        true
    }

    override fun toString(): String = "AndroidConnectivityObserver(redacted)"
}
