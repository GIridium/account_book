package com.example.account_book.auth

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel

internal class RefreshFlightKey(
    val canonicalUserId: String,
    val generation: Long,
) {
    init {
        requireCanonicalUserId(canonicalUserId)
        require(generation > 0) { "INVALID_ACCESS_GENERATION" }
    }

    override fun equals(other: Any?): Boolean =
        other is RefreshFlightKey && canonicalUserId == other.canonicalUserId && generation == other.generation

    override fun hashCode(): Int = 31 * canonicalUserId.hashCode() + generation.hashCode()

    override fun toString(): String = "RefreshFlightKey(redacted)"
}

internal class RefreshSingleFlight(
    private val refreshScope: CoroutineScope,
) : AutoCloseable {
    private val lock = Any()
    private val flights = mutableMapOf<RefreshFlightKey, Deferred<RefreshRecoveryResult>>()
    private var closed = false

    suspend fun execute(
        key: RefreshFlightKey,
        refresh: suspend () -> RefreshRecoveryResult,
    ): RefreshRecoveryResult {
        val deferred = synchronized(lock) {
            check(!closed) { "REFRESH_SCOPE_CLOSED" }
            flights[key] ?: refreshScope.async { refresh() }.also { created ->
                flights[key] = created
                created.invokeOnCompletion {
                    synchronized(lock) {
                        if (flights[key] === created) flights.remove(key)
                    }
                }
            }
        }
        return deferred.await()
    }

    override fun close() {
        synchronized(lock) {
            if (closed) return
            closed = true
        }
        refreshScope.cancel()
    }

    override fun toString(): String = "RefreshSingleFlight(redacted)"
}
