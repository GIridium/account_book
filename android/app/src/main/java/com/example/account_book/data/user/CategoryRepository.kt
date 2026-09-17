package com.example.account_book.data.user

import com.example.account_book.di.UserSessionComponent
import com.example.account_book.domain.category.Category
import com.example.account_book.network.api.BusinessApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal enum class CategoryRefreshState { FRESH, STALE, UNAVAILABLE }
internal class CategoryCatalog internal constructor(val categories: List<Category>, val state: CategoryRefreshState, val failureCategory: String? = null) { override fun toString() = "CategoryCatalog(redacted)" }

internal class CategoryRepository(
    private val component: UserSessionComponent,
    private val businessApi: BusinessApi,
    private val authenticatedUserId: () -> String?,
    private val clock: () -> Long = System::currentTimeMillis,
    private val publisher: CategoryCatalogPublisher = CategoryCatalogPublisher(),
) {
    private val refreshMutex = Mutex()
    private var activeRefresh: CompletableDeferred<CategoryCatalog>? = null

    suspend fun refresh(): CategoryCatalog {
        var leader = false
        val refresh = refreshMutex.withLock {
            activeRefresh ?: CompletableDeferred<CategoryCatalog>().also {
                activeRefresh = it
                leader = true
            }
        }
        if (leader) {
            try {
                refresh.complete(refreshOnce())
            } catch (failure: Throwable) {
                refresh.completeExceptionally(failure)
            } finally {
                refreshMutex.withLock {
                    if (activeRefresh === refresh) activeRefresh = null
                }
            }
        }
        return refresh.await()
    }

    private suspend fun refreshOnce(): CategoryCatalog {
        val expected = component.canonicalOwner(); requireIdentity(expected)
        val response = try { businessApi.getCategories() }
        catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
        catch (_: java.io.IOException) { return failedCatalog("TRANSPORT_FAILURE") }
        catch (_: Exception) { return failedCatalog("CATALOG_REJECTED") }
        if (!response.isSuccessful) {
            response.errorBody()?.close()
            return failedCatalog(when (response.code()) {
                401, 403 -> "AUTHENTICATION_REQUIRED"
                in 500..599 -> "SERVICE_FAILURE"
                else -> "CATALOG_REJECTED"
            })
        }
        val validated = try { CategoryCatalogValidator.validate(requireNotNull(response.body())) } catch (_: Exception) { return cached(false) }
        requireIdentity(expected)
        val handle = component.databaseHandle(); publisher.publish(handle.database(), validated, clock()); requireIdentity(expected)
        check(handle.isActive() && component.databaseHandle() === handle)
        return cached(true)
    }
    private suspend fun failedCatalog(category: String): CategoryCatalog {
        val cached = cached(false)
        return CategoryCatalog(cached.categories, cached.state, category)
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
