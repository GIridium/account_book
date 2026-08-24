package com.example.account_book.network.client

import com.example.account_book.auth.RefreshSingleFlight
import com.example.account_book.auth.TokenCoordinator
import com.example.account_book.network.ApprovedOriginPolicy
import com.example.account_book.network.api.BusinessApi
import com.example.account_book.network.api.ProtectedAuthApi
import com.example.account_book.network.api.PublicAuthApi
import com.example.account_book.network.api.RefreshApi
import com.example.account_book.network.client.ApprovedOriginInterceptor.AuthorizationMode
import com.example.account_book.security.RefreshCredentialStore
import com.google.gson.Gson
import kotlinx.coroutines.CoroutineScope
import okhttp3.Authenticator
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.TimeUnit

internal class ApiClientFactory(
    private val isDebuggable: Boolean,
    private val releaseHttpsOrigins: Set<String>,
    private val tokenCoordinator: TokenCoordinator,
    private val credentialStore: RefreshCredentialStore,
    private val refreshScope: CoroutineScope,
) {
    fun create(baseOrigin: String): ControlledApiClients {
        val approvedOrigin = ApprovedOriginPolicy.requireApproved(
            origin = baseOrigin,
            isDebuggable = isDebuggable,
            releaseHttpsOrigins = releaseHttpsOrigins,
        )
        val publicAuthClient = newClient(approvedOrigin, AuthorizationMode.NONE, Authenticator.NONE)
        val refreshClient = newClient(approvedOrigin, AuthorizationMode.NONE, Authenticator.NONE)
        val refreshApi = retrofit(approvedOrigin, refreshClient).create(RefreshApi::class.java)
        val singleFlight = RefreshSingleFlight(refreshScope)
        val sessionRefreshRecovery = SharedSessionRefreshRecovery(
            credentialStore = credentialStore,
            refreshApi = refreshApi,
        )
        val businessAuthenticator = BusinessAuthenticator(
            approvedOrigin = approvedOrigin,
            tokenCoordinator = tokenCoordinator,
            credentialStore = credentialStore,
            refreshRecovery = sessionRefreshRecovery,
            singleFlight = singleFlight,
        )
        val authorizedClient = newClient(
            approvedOrigin,
            AuthorizationMode.ACCESS_TOKEN,
            businessAuthenticator,
        )

        return ControlledApiClients(
            publicAuthClient = publicAuthClient,
            authorizedClient = authorizedClient,
            refreshClient = refreshClient,
            publicAuthApi = retrofit(approvedOrigin, publicAuthClient).create(PublicAuthApi::class.java),
            protectedAuthApi = retrofit(approvedOrigin, authorizedClient).create(ProtectedAuthApi::class.java),
            refreshApi = refreshApi,
            businessApi = retrofit(approvedOrigin, authorizedClient).create(BusinessApi::class.java),
            sessionRefreshRecovery = sessionRefreshRecovery,
            singleFlight = singleFlight,
        )
    }

    private fun newClient(
        approvedOrigin: HttpUrl,
        authorizationMode: AuthorizationMode,
        authenticator: Authenticator,
    ): OkHttpClient = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .writeTimeout(WRITE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .callTimeout(CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .authenticator(authenticator)
        .addInterceptor(
            ApprovedOriginInterceptor(
                approvedOrigin = approvedOrigin,
                authorizationMode = authorizationMode,
                tokenCoordinator = if (authorizationMode == AuthorizationMode.ACCESS_TOKEN) tokenCoordinator else null,
            ),
        )
        .build()

    private fun retrofit(baseUrl: HttpUrl, client: OkHttpClient): Retrofit = Retrofit.Builder()
        .baseUrl(baseUrl)
        .client(client)
        .addConverterFactory(GsonConverterFactory.create(Gson()))
        .build()

    private companion object {
        const val CONNECT_TIMEOUT_SECONDS = 10L
        const val READ_TIMEOUT_SECONDS = 15L
        const val WRITE_TIMEOUT_SECONDS = 15L
        const val CALL_TIMEOUT_SECONDS = 30L
    }
}

internal class ControlledApiClients(
    val publicAuthClient: OkHttpClient,
    val authorizedClient: OkHttpClient,
    val refreshClient: OkHttpClient,
    val publicAuthApi: PublicAuthApi,
    val protectedAuthApi: ProtectedAuthApi,
    val refreshApi: RefreshApi,
    val businessApi: BusinessApi,
    val sessionRefreshRecovery: SessionRefreshRecovery,
    private val singleFlight: RefreshSingleFlight,
) : AutoCloseable {
    override fun close() = singleFlight.close()
}
