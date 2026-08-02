package com.example.account_book.data.user.entity

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.example.account_book.data.user.BookType
import com.example.account_book.data.user.UserDatabaseSchema
import com.example.account_book.data.user.UserSyncState

@Entity(tableName = UserDatabaseSchema.BOOKS)
data class BookEntity(
    @PrimaryKey
    val bookKey: String = UserDatabaseSchema.PERSONAL_BOOK_KEY,
    val type: BookType = BookType.PERSONAL,
    val remoteBookId: Long? = null,
    val memberRole: String? = null,
    val currencyCode: String = UserDatabaseSchema.CURRENCY_CNY,
    val syncState: UserSyncState = UserSyncState.LOCAL_ONLY,
    val lastSuccessfulCategoryCatalogAt: Long? = null,
)
