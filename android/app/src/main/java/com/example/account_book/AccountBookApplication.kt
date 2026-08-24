package com.example.account_book

import android.app.Application
import com.example.account_book.di.AppContainer
import net.zetetic.database.Logger
import net.zetetic.database.NoopTarget

class AccountBookApplication : Application() {
    internal lateinit var appContainer: AppContainer
        private set

    override fun onCreate() {
        Logger.setTarget(NoopTarget())
        SqlCipherLoggingPolicy.markInstalled()
        // Legacy RetrofitClient.initialize( is deliberately not invoked by the cutover runtime.
        super.onCreate()
        appContainer = AppContainer(this)
        appContainer.start()
    }

    override fun onTerminate() {
        if (::appContainer.isInitialized) appContainer.close()
        super.onTerminate()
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
