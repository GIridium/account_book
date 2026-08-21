package com.example.account_book.auth

internal class TokenCoordinator {
    private val lock = Any()
    private var lastGeneration = 0L
    private var currentSession: AccessSession? = null

    fun replaceSession(session: AccessSession): AuthorizationSnapshot = synchronized(lock) {
        val published = session.withGeneration(nextGeneration())
        currentSession = published
        published.authorizationSnapshot()
    }

    fun authorizationSnapshot(): AuthorizationSnapshot? = synchronized(lock) {
        currentSession?.authorizationSnapshot()
    }

    fun publishRefresh(
        expectedRequest: RequestAuthenticationTag,
        refreshedSession: AccessSession,
    ): AuthorizationSnapshot? = synchronized(lock) {
        val current = currentSession ?: return@synchronized null
        if (
            current.canonicalUserId != expectedRequest.canonicalUserId ||
            current.generation != expectedRequest.generation ||
            refreshedSession.canonicalUserId != expectedRequest.canonicalUserId
        ) {
            return@synchronized null
        }
        val published = refreshedSession.withGeneration(nextGeneration())
        currentSession = published
        published.authorizationSnapshot()
    }

    fun clearIfCurrent(expectedRequest: RequestAuthenticationTag): Boolean = synchronized(lock) {
        val current = currentSession ?: return@synchronized false
        if (
            current.canonicalUserId != expectedRequest.canonicalUserId ||
            current.generation != expectedRequest.generation
        ) {
            return@synchronized false
        }
        currentSession = null
        true
    }

    override fun toString(): String = "TokenCoordinator(redacted)"

    private fun nextGeneration(): Long {
        check(lastGeneration < Long.MAX_VALUE) { "ACCESS_GENERATION_EXHAUSTED" }
        lastGeneration += 1
        return lastGeneration
    }
}
