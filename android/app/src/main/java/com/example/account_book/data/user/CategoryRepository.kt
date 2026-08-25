package com.example.account_book.data.user

import com.example.account_book.di.UserSessionComponent
import com.example.account_book.domain.category.Category
import com.example.account_book.network.api.BusinessApi

internal enum class CategoryRefreshState { FRESH, STALE, UNAVAILABLE }
internal class CategoryCatalog internal constructor(val categories: List<Category>, val state: CategoryRefreshState) { override fun toString() = "CategoryCatalog(redacted)" }

internal class CategoryRepository(
    private val component: UserSessionComponent,
    private val businessApi: BusinessApi,
    private val authenticatedUserId: () -> String?,
    private val clock: () -> Long = System::currentTimeMillis,
    private val publisher: CategoryCatalogPublisher = CategoryCatalogPublisher(),
) {
    suspend fun refresh(): CategoryCatalog {
        val expected = component.canonicalOwner(); requireIdentity(expected)
        val response = try { businessApi.getCategories() } catch (_: Exception) { return cached(false) }
        if (!response.isSuccessful) { response.errorBody()?.close(); return cached(false) }
        val validated = try { CategoryCatalogValidator.validate(requireNotNull(response.body())) } catch (_: Exception) { return cached(false) }
        requireIdentity(expected)
        val handle = component.databaseHandle(); publisher.publish(handle.database(), validated, clock()); requireIdentity(expected)
        check(handle.isActive() && component.databaseHandle() === handle)
        return cached(true)
    }
    suspend fun cached(fresh: Boolean = false): CategoryCatalog {
        val expected = component.canonicalOwner(); requireIdentity(expected); val db = component.databaseHandle().database()
        val rows = db.categories().findAll(); val active = rows.filter { it.isActive }.map { Category(it.code, it.name, it.type, it.icon, true) }
        return CategoryCatalog(active, when { fresh -> CategoryRefreshState.FRESH; active.isNotEmpty() && rows.any { it.lastSeenInCatalogAt > 0 } -> CategoryRefreshState.STALE; else -> CategoryRefreshState.UNAVAILABLE })
    }
    suspend fun allForDisplay(): List<Category> { val expected=component.canonicalOwner(); requireIdentity(expected); return component.databaseHandle().database().categories().findAll().map { Category(it.code,it.name,it.type,it.icon,it.isActive) } }
    private fun requireIdentity(expected: String) { check(authenticatedUserId() == expected && component.ownerMatches(expected) && component.databaseHandle().userId == expected) { "CATEGORY_IDENTITY_CHANGED" } }
    override fun toString() = "CategoryRepository(redacted)"
}
