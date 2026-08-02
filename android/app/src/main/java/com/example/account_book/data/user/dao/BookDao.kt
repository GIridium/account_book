package com.example.account_book.data.user.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.account_book.data.user.UserDatabaseSchema
import com.example.account_book.data.user.entity.BookEntity

@Dao
interface BookDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(book: BookEntity)

    @Query("SELECT * FROM books WHERE bookKey = :bookKey")
    suspend fun findByKey(bookKey: String = UserDatabaseSchema.PERSONAL_BOOK_KEY): BookEntity?

    @Query("SELECT * FROM books ORDER BY bookKey")
    suspend fun findAll(): List<BookEntity>
}
