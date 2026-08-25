package com.example.account_book.di

import com.example.account_book.data.user.UserDatabaseHandle
import com.example.account_book.data.user.TransactionRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel

internal class UserSessionComponent(
    private val canonicalUserId: String,
    databaseHandle: UserDatabaseHandle,
    private val scope: CoroutineScope,
) {
    private val lock = Any()
    private var acceptingReferences = true
    private var handle: UserDatabaseHandle? = databaseHandle
    private var transactions: TransactionRepository? = null

    init {
        check(databaseHandle.userId == canonicalUserId) { "USER_COMPONENT_OWNER_MISMATCH" }
    }

    fun databaseHandle(): UserDatabaseHandle = synchronized(lock) {
        check(acceptingReferences) { "USER_SESSION_COMPONENT_REVOKED" }
        val current = checkNotNull(handle) { "USER_SESSION_COMPONENT_CLEARED" }
        check(current.userId == canonicalUserId && current.isActive()) { "USER_SESSION_COMPONENT_REVOKED" }
        current
    }

    fun transactionRepository(): TransactionRepository = synchronized(lock) {
        databaseHandle()
        transactions ?: TransactionRepository(this).also { transactions = it }
    }

    fun blockNewReferencesAndStopScope() = synchronized(lock) {
        if (!acceptingReferences) return@synchronized
        acceptingReferences = false
        scope.cancel()
    }

    fun clearReferences() = synchronized(lock) {
        check(!acceptingReferences) { "USER_SESSION_COMPONENT_ACTIVE" }
        transactions = null
        handle = null
    }

    internal fun ownerMatches(userId: String): Boolean = canonicalUserId == userId

    override fun toString(): String = "UserSessionComponent(redacted)"
}
