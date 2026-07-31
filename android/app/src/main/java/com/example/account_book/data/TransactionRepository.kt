// app/src/main/java/com/example/account_book/data/TransactionRepository.kt
package com.example.account_book.data

import com.example.account_book.model.Transaction
import com.example.account_book.model.TransactionType
import java.util.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import com.example.account_book.data.local.dao.TransactionDao
import com.example.account_book.data.local.SyncState
import com.example.account_book.data.mapper.toEntity
import com.example.account_book.data.mapper.toDomainModel
import com.example.account_book.security.DiagnosticCategory
import com.example.account_book.security.SafeDiagnosticLogger

object TransactionRepository {
    private lateinit var dao: TransactionDao
    private val scope = CoroutineScope(Dispatchers.IO)

    fun init(transactionDao: TransactionDao) {
        dao = transactionDao
        // Initials sync automatically when app starts
        scope.launch {
            syncData()
        }
    }

    fun getAllTransactionsFlow(): Flow<List<Transaction>> {
        return dao.getAllTransactionsFlow().map { list -> list.map { it.toDomainModel() } }
    }

    suspend fun addTransaction(transaction: Transaction) {
        try {
            val entity = transaction.toEntity(SyncState.PENDING_UPDATE).copy(
                updateTime = System.currentTimeMillis()
            )
            val newId = dao.insertTransaction(entity)
            triggerBackgroundSync()
        } catch (e: Exception) {
            SafeDiagnosticLogger.record(DiagnosticCategory.TRANSACTION_WRITE_FAILED)
        }
    }

    suspend fun updateTransaction(transaction: Transaction) {
        try {
            val entity = transaction.toEntity(SyncState.PENDING_UPDATE).copy(
                updateTime = System.currentTimeMillis()
            )
            dao.updateTransaction(entity)
            triggerBackgroundSync()
        } catch (e: Exception) {
            SafeDiagnosticLogger.record(DiagnosticCategory.TRANSACTION_WRITE_FAILED)
        }
    }

    suspend fun deleteTransaction(id: Long) {
        try {
            dao.markAsDeleted(id)
            triggerBackgroundSync()
        } catch (e: Exception) {
            SafeDiagnosticLogger.record(DiagnosticCategory.TRANSACTION_WRITE_FAILED)
        }
    }

    suspend fun getAllTransactions(): List<Transaction> {
        return try {
            dao.getAllTransactionsList().map { it.toDomainModel() }
        } catch (e: Exception) {
            SafeDiagnosticLogger.record(DiagnosticCategory.TRANSACTION_LOAD_FAILED)
            emptyList()
        }
    }

    suspend fun getTransaction(id: Long): Transaction? {
        return try {
            val networkTransaction = com.example.account_book.network.RetrofitClient.apiService.getTransaction(id)
            val domainTrans = com.example.account_book.utils.Mapper.toTransaction(networkTransaction)
            // Update local
            dao.insertTransaction(domainTrans.toEntity(SyncState.SYNCED))
            domainTrans
        } catch (e: Exception) {
            SafeDiagnosticLogger.record(DiagnosticCategory.TRANSACTION_LOAD_FAILED)
            // Fallback to local
            dao.getTransactionById(id)?.toDomainModel()
        }
    }

    suspend fun getTransactionsByDateRange(start: Date, end: Date): List<Transaction> {
        return dao.getTransactionsByDateRange(start.time, end.time).map { it.toDomainModel() }
    }

    suspend fun getTodayTransactions(): List<Transaction> {
        val calendar = Calendar.getInstance()
        calendar.set(Calendar.HOUR_OF_DAY, 0)
        calendar.set(Calendar.MINUTE, 0)
        calendar.set(Calendar.SECOND, 0)
        calendar.set(Calendar.MILLISECOND, 0)
        val startOfDay = calendar.time

        calendar.set(Calendar.HOUR_OF_DAY, 23)
        calendar.set(Calendar.MINUTE, 59)
        calendar.set(Calendar.SECOND, 59)
        calendar.set(Calendar.MILLISECOND, 999)
        val endOfDay = calendar.time

        return getTransactionsByDateRange(startOfDay, endOfDay)
    }

    suspend fun getThisWeekTransactions(): List<Transaction> {
        val calendar = Calendar.getInstance()
        calendar.set(Calendar.DAY_OF_WEEK, calendar.firstDayOfWeek)
        calendar.set(Calendar.HOUR_OF_DAY, 0)
        calendar.set(Calendar.MINUTE, 0)
        calendar.set(Calendar.SECOND, 0)
        calendar.set(Calendar.MILLISECOND, 0)
        val startOfWeek = calendar.time

        calendar.add(Calendar.WEEK_OF_YEAR, 1)
        calendar.add(Calendar.MILLISECOND, -1)
        val endOfWeek = calendar.time

        return getTransactionsByDateRange(startOfWeek, endOfWeek)
    }

    suspend fun getThisMonthTransactions(): List<Transaction> {
        val calendar = Calendar.getInstance()
        calendar.set(Calendar.DAY_OF_MONTH, 1)
        calendar.set(Calendar.HOUR_OF_DAY, 0)
        calendar.set(Calendar.MINUTE, 0)
        calendar.set(Calendar.SECOND, 0)
        calendar.set(Calendar.MILLISECOND, 0)
        val startOfMonth = calendar.time

        calendar.add(Calendar.MONTH, 1)
        calendar.add(Calendar.MILLISECOND, -1)
        val endOfMonth = calendar.time

        return getTransactionsByDateRange(startOfMonth, endOfMonth)
    }

    suspend fun getCustomRangeTransactions(start: Date, end: Date): List<Transaction> {
        return getTransactionsByDateRange(start, end)
    }

    private fun triggerBackgroundSync() {
        scope.launch {
            syncData()
        }
    }

    suspend fun syncData() {
        try {
            // Push local changes to remote
            val pending = dao.getPendingTransactions()
            for (entity in pending) {
                val transaction = entity.toDomainModel()
                if (entity.syncState == SyncState.PENDING_DELETE) {
                    try {
                        com.example.account_book.network.RetrofitClient.apiService.deleteTransaction(entity.id)
                        dao.deleteTransaction(entity.id)
                    } catch (e: Exception) { SafeDiagnosticLogger.record(DiagnosticCategory.TRANSACTION_SYNC_FAILED) }
                } else if (entity.syncState == SyncState.PENDING_UPDATE) {
                    try {
                        val networkTransaction = com.example.account_book.utils.Mapper.toNetworkTransaction(transaction)
                        com.example.account_book.network.RetrofitClient.apiService.updateTransaction(transaction.id, networkTransaction)
                        dao.updateTransaction(entity.copy(syncState = SyncState.SYNCED))
                    } catch (e: Exception) {
                        try {
                            // Try create if update fails or it's a new item on local
                            val networkTransaction = com.example.account_book.utils.Mapper.toNetworkTransaction(transaction)
                            val newRemote = com.example.account_book.network.RetrofitClient.apiService.createTransaction(networkTransaction)
                            val newId = newRemote.id ?: entity.id
                            if (newId != entity.id) {
                                dao.deleteTransaction(entity.id)
                                dao.insertTransaction(entity.copy(id = newId, syncState = SyncState.SYNCED))
                            } else {
                                dao.updateTransaction(entity.copy(syncState = SyncState.SYNCED))
                            }
                        } catch (e2: Exception) { SafeDiagnosticLogger.record(DiagnosticCategory.TRANSACTION_SYNC_FAILED) }
                    }
                }
            }

            // Pull remote changes
            val remoteList = try {
                com.example.account_book.network.RetrofitClient.apiService.getTransactions()
            } catch (e: Exception) {
                SafeDiagnosticLogger.record(DiagnosticCategory.TRANSACTION_SYNC_FAILED)
                return // If backend is unavailable, skip pulling
            }
            val remoteTransactions = remoteList.map { com.example.account_book.utils.Mapper.toTransaction(it) }

            remoteTransactions.forEach { rem ->
                val local = dao.getTransactionById(rem.id)
                if (local == null) {
                    // Check if a pending delete hasn't been processed yet? We just synced pending deletes.
                    // Meaning it's truly new from remote or was cleanly deleted here but exists there.
                    dao.insertTransaction(rem.toEntity(SyncState.SYNCED).copy(updateTime = System.currentTimeMillis()))
                } else if (local.syncState == SyncState.SYNCED) {
                    // Update local if it's already fully synced and remote changed
                    dao.updateTransaction(rem.toEntity(SyncState.SYNCED).copy(updateTime = System.currentTimeMillis()))
                } else {
                    // Conflict: Local has changes (`PENDING_UPDATE`).
                    // Resolving conflict based on updateTime, but since remote doesn't have an explicit updateTime in the API (or does it?),
                    // Here we assume local wins if it has PENDING updates since it was explicitly changed offline.
                    // Alternatively, we could compare timestamps if the backend provides it.
                    // For now, keep local if PENDING_UPDATE
                }
            }
        } catch (e: Exception) {
            SafeDiagnosticLogger.record(DiagnosticCategory.TRANSACTION_SYNC_FAILED)
        }
    }

    // 修复：添加无参数重载版本
    suspend fun getSummary(): Summary {
        return getSummary(getAllTransactions())
    }

    fun getSummary(transactions: List<Transaction>): Summary {
        var totalIncome = 0.0
        var totalExpense = 0.0

        transactions.forEach { transaction ->
            when (transaction.type) {
                TransactionType.INCOME -> totalIncome += transaction.amount
                TransactionType.EXPENSE -> totalExpense += transaction.amount
            }
        }

        return Summary(totalIncome, totalExpense)
    }

    data class Summary(
        val totalIncome: Double,
        val totalExpense: Double
    )
}
