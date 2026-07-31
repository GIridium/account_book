package com.example.account_book

import android.app.Application
import android.content.pm.ApplicationInfo
import com.example.account_book.network.RetrofitClient
import net.zetetic.database.Logger
import net.zetetic.database.NoopTarget

class AccountBookApplication : Application() {
    override fun onCreate() {
        Logger.setTarget(NoopTarget())
        SqlCipherLoggingPolicy.markInstalled()
        super.onCreate()
        RetrofitClient.initialize(
            isDebuggable = applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0,
        )
    }
}

internal object SqlCipherLoggingPolicy {
    @Volatile
    private var installed = false

    fun markInstalled() {
        installed = true
    }

    fun requireInstalled() {
        check(installed) { "SQLCIPHER_LOGGING_POLICY_NOT_INSTALLED" }
    }
}
