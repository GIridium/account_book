package com.example.account_book.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.example.account_book.data.local.dao.BudgetDao
import com.example.account_book.data.local.dao.TransactionDao
import com.example.account_book.data.local.entity.BudgetEntity
import com.example.account_book.data.local.entity.TransactionEntity

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(entities = [TransactionEntity::class, BudgetEntity::class], version = 2, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun transactionDao(): TransactionDao
    abstract fun budgetDao(): BudgetDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(database: SupportSQLiteDatabase) {
                // To safely update BudgetEntity with a new Long primary key,
                // we recreate the table, copy data, and rename it.
                // Depending on precise schema changes, here is the safe table reconstruction:
                database.execSQL("CREATE TABLE IF NOT EXISTS `budgets_new` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `category` TEXT NOT NULL, `limitAmount` REAL NOT NULL, `spent` REAL NOT NULL, `syncState` TEXT NOT NULL)")
                database.execSQL("INSERT INTO `budgets_new` (`category`, `limitAmount`, `spent`, `syncState`) SELECT `category`, `limitAmount`, `spent`, `syncState` FROM `budgets`")
                database.execSQL("DROP TABLE `budgets`")
                database.execSQL("ALTER TABLE `budgets_new` RENAME TO `budgets`")
            }
        }

        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "account_book_db"
                )
                // Development: fallbackToDestructiveMigration (卸载重装方案类似，破坏性重建)
                // Production: MIGRATION_1_2 (线上无损迁移方案)
                .addMigrations(MIGRATION_1_2)
                .fallbackToDestructiveMigration()
                .build()
                INSTANCE = instance
                instance
            }
        }
    }
}

