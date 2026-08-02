package com.example.account_book.data.user

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import com.example.account_book.data.user.dao.BookDao
import com.example.account_book.data.user.dao.BudgetDao
import com.example.account_book.data.user.dao.CategoryDao
import com.example.account_book.data.user.dao.ConflictDao
import com.example.account_book.data.user.dao.SyncOperationDao
import com.example.account_book.data.user.dao.TransactionDao
import com.example.account_book.data.user.entity.BookEntity
import com.example.account_book.data.user.entity.BudgetEntity
import com.example.account_book.data.user.entity.CategoryEntity
import com.example.account_book.data.user.entity.ConflictEntity
import com.example.account_book.data.user.entity.SyncOperationEntity
import com.example.account_book.data.user.entity.TransactionEntity

@Database(
    entities = [
        BookEntity::class,
        CategoryEntity::class,
        TransactionEntity::class,
        BudgetEntity::class,
        SyncOperationEntity::class,
        ConflictEntity::class,
    ],
    version = UserDatabaseSchema.VERSION,
    exportSchema = true,
)
@TypeConverters(UserDatabaseSchema::class)
abstract class UserDatabase : RoomDatabase() {
    abstract fun books(): BookDao
    abstract fun categories(): CategoryDao
    abstract fun transactions(): TransactionDao
    abstract fun budgets(): BudgetDao
    abstract fun syncOperations(): SyncOperationDao
    abstract fun conflicts(): ConflictDao
}
