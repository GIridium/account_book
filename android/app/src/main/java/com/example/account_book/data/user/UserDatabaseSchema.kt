package com.example.account_book.data.user

import androidx.room.TypeConverter
import java.util.UUID

class UserDatabaseSchema {
    @TypeConverter
    fun uuidToString(value: UUID?): String? = value?.toString()

    @TypeConverter
    fun stringToUuid(value: String?): UUID? = value?.let(UUID::fromString)

    @TypeConverter
    fun userSyncStateToString(value: UserSyncState?): String? = value?.name

    @TypeConverter
    fun stringToUserSyncState(value: String?): UserSyncState? = value?.let(UserSyncState::valueOf)

    @TypeConverter
    fun bookTypeToString(value: BookType?): String? = value?.name

    @TypeConverter
    fun stringToBookType(value: String?): BookType? = value?.let(BookType::valueOf)

    @TypeConverter
    fun categoryTypeToString(value: CategoryType?): String? = value?.name

    @TypeConverter
    fun stringToCategoryType(value: String?): CategoryType? = value?.let(CategoryType::valueOf)

    @TypeConverter
    fun syncEntityTypeToString(value: SyncEntityType?): String? = value?.name

    @TypeConverter
    fun stringToSyncEntityType(value: String?): SyncEntityType? = value?.let(SyncEntityType::valueOf)

    @TypeConverter
    fun syncOperationTypeToString(value: SyncOperationType?): String? = value?.name

    @TypeConverter
    fun stringToSyncOperationType(value: String?): SyncOperationType? = value?.let(SyncOperationType::valueOf)

    @TypeConverter
    fun syncAttemptStateToString(value: SyncAttemptState?): String? = value?.name

    @TypeConverter
    fun stringToSyncAttemptState(value: String?): SyncAttemptState? = value?.let(SyncAttemptState::valueOf)

    @TypeConverter
    fun syncOperationStatusToString(value: SyncOperationStatus?): String? = value?.name

    @TypeConverter
    fun stringToSyncOperationStatus(value: String?): SyncOperationStatus? = value?.let(SyncOperationStatus::valueOf)

    @TypeConverter
    fun conflictTypeToString(value: ConflictType?): String? = value?.name

    @TypeConverter
    fun stringToConflictType(value: String?): ConflictType? = value?.let(ConflictType::valueOf)

    @TypeConverter
    fun conflictResolutionStatusToString(value: ConflictResolutionStatus?): String? = value?.name

    @TypeConverter
    fun stringToConflictResolutionStatus(value: String?): ConflictResolutionStatus? =
        value?.let(ConflictResolutionStatus::valueOf)

    companion object {
        const val VERSION = 1
        const val PERSONAL_BOOK_KEY = "personal"
        const val SHARED_BOOK_KEY_PREFIX = "shared:"
        const val CURRENCY_CNY = "CNY"

        const val BOOKS = "books"
        const val CATEGORIES = "categories"
        const val TRANSACTIONS = "transactions"
        const val BUDGETS = "budgets"
        const val SYNC_OPERATIONS = "sync_operations"
        const val CONFLICTS = "conflicts"
    }
}
