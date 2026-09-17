package com.example.account_book.data.user

import com.example.account_book.data.user.entity.BudgetEntity
import com.example.account_book.di.UserSessionComponent
import com.example.account_book.domain.budget.Budget
import com.example.account_book.domain.budget.BudgetChange
import com.example.account_book.domain.budget.BudgetDraft
import java.util.UUID
import java.time.Clock
import java.time.YearMonth
import java.time.ZoneId

internal class BudgetRepository(private val component: UserSessionComponent, uuidFactory: () -> UUID = UUID::randomUUID, observer: BudgetWriteObserver = BudgetWriteObserver.NONE, private val clock: Clock = Clock.systemUTC()) {
    private val local = BudgetLocalDataSource(uuidFactory, observer)
    suspend fun create(draft: BudgetDraft) = withDb { local.create(it, draft).domain() }
    suspend fun update(expectedVersion: Long, change: BudgetChange) = withDb { local.update(it, expectedVersion, change).domain() }
    suspend fun delete(categoryCode: String, expectedVersion: Long, bookKey: String = UserDatabaseSchema.PERSONAL_BOOK_KEY) = withDb { local.delete(it, bookKey, categoryCode, expectedVersion) }
    fun currentMonth(): YearMonth = YearMonth.now(clock.withZone(ZoneId.of("Asia/Shanghai")))
    suspend fun list(bookKey: String = UserDatabaseSchema.PERSONAL_BOOK_KEY, month: YearMonth = currentMonth()): List<Budget> = withDb { db ->
        check(bookKey == UserDatabaseSchema.PERSONAL_BOOK_KEY)
        db.budgets().findByBook(bookKey).map { entity ->
            entity.copy(
                spentCents = db.transactions().sumVisibleExpenseCents(bookKey, entity.categoryCode, month.atDay(1).toEpochDay(), month.plusMonths(1).atDay(1).toEpochDay()),
            ).domain()
        }
    }
    private suspend fun <T> withDb(block: suspend (UserDatabase) -> T): T { val handle = component.databaseHandle(); val result = block(handle.database()); check(handle.isActive() && component.databaseHandle() === handle) { "USER_SESSION_CHANGED" }; return result }
    private fun BudgetEntity.domain() = Budget(bookKey, categoryCode, limitCents, spentCents, serverVersion, syncState)
    override fun toString() = "BudgetRepository(redacted)"
}
