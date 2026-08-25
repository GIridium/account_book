package com.example.account_book.data.user

import com.example.account_book.data.user.entity.TransactionEntity
import com.example.account_book.di.UserSessionComponent
import com.example.account_book.domain.money.MoneyCents
import com.example.account_book.domain.transaction.NewTransaction
import com.example.account_book.domain.transaction.Transaction
import com.example.account_book.domain.transaction.TransactionChange
import java.time.LocalDate
import java.util.UUID

internal class TransactionRepository(
    private val component: UserSessionComponent,
    uuidFactory: () -> UUID = UUID::randomUUID,
    observer: TransactionWriteObserver = TransactionWriteObserver.NONE,
) {
    private val local = TransactionLocalDataSource(uuidFactory, observer)

    suspend fun create(draft: NewTransaction): Transaction = withCurrentDatabase { database ->
        local.create(database, draft).toDomain()
    }

    suspend fun update(localId: UUID, expectedVersion: Long, change: TransactionChange): Transaction =
        withCurrentDatabase { database -> local.update(database, localId, expectedVersion, change).toDomain() }

    suspend fun delete(localId: UUID, expectedVersion: Long) = withCurrentDatabase { database ->
        local.delete(database, localId, expectedVersion)
    }

    suspend fun find(localId: UUID): Transaction? = withCurrentDatabase { database ->
        database.transactions().findByLocalId(localId)?.toDomain()
    }

    suspend fun list(bookKey: String = UserDatabaseSchema.PERSONAL_BOOK_KEY): List<Transaction> =
        withCurrentDatabase { database ->
            check(bookKey == UserDatabaseSchema.PERSONAL_BOOK_KEY) { "PERSONAL_BOOK_REQUIRED" }
            database.transactions().findByBook(bookKey).map { it.toDomain() }
        }

    private suspend fun <T> withCurrentDatabase(block: suspend (UserDatabase) -> T): T {
        val handle = component.databaseHandle()
        val result = block(handle.database())
        check(handle.isActive() && component.databaseHandle() === handle) { "USER_SESSION_CHANGED" }
        return result
    }

    private fun TransactionEntity.toDomain(): Transaction = Transaction(
        localId = localId,
        remoteId = remoteId,
        bookKey = bookKey,
        clientTransactionId = clientTransactionId,
        amount = MoneyCents.fromCents(amountCents),
        categoryCode = categoryCode,
        type = type,
        remark = remark,
        merchant = merchant,
        occurredOn = LocalDate.ofEpochDay(occurredAt),
        serverVersion = serverVersion,
        syncState = syncState,
    )

    override fun toString(): String = "TransactionRepository(redacted)"
}
