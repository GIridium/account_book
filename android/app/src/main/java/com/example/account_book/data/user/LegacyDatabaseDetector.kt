package com.example.account_book.data.user

import android.content.Context
import java.io.File

internal class LegacyDatabaseDetector(
    private val legacyDatabaseFile: File,
) {
    fun exists(): Boolean = legacyDatabaseFile.isFile

    companion object {
        private const val LEGACY_DATABASE_NAME = "account_book_db"

        fun create(context: Context): LegacyDatabaseDetector =
            LegacyDatabaseDetector(context.getDatabasePath(LEGACY_DATABASE_NAME))
    }
}
