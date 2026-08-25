package com.example.account_book.data.user

import androidx.room.withTransaction
import com.example.account_book.data.user.entity.CategoryEntity
import com.example.account_book.domain.category.Category

internal fun interface CategoryPublishObserver { fun afterWrite(); companion object { val NONE = CategoryPublishObserver {} } }

internal class CategoryCatalogPublisher(private val observer: CategoryPublishObserver = CategoryPublishObserver.NONE) {
    suspend fun publish(database: UserDatabase, catalog: List<Category>, publishedAt: Long) = database.withTransaction {
        val incoming = catalog.associateBy { it.code }
        val existing = database.categories().findAll()
        val rows = buildList {
            addAll(catalog.map { CategoryEntity(it.code, it.name, it.type, it.icon, true, publishedAt) })
            addAll(existing.filter { it.code !in incoming }.map { it.copy(isActive = false) })
        }
        database.categories().upsertAll(rows)
        observer.afterWrite()
    }
}
