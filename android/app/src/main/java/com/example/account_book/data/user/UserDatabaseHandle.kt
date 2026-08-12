package com.example.account_book.data.user

internal class UserDatabaseHandle internal constructor(
    val userId: String,
    database: UserDatabase?,
) {
    @Volatile
    private var active = true

    @Volatile
    private var databaseReference: UserDatabase? = database

    fun isActive(): Boolean = active

    fun database(): UserDatabase {
        check(active) { "USER_DATABASE_HANDLE_REVOKED" }
        return checkNotNull(databaseReference) { "USER_DATABASE_UNAVAILABLE" }
    }

    internal fun revoke() {
        active = false
        databaseReference = null
    }
}
