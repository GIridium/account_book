package com.example.account_book.sync

import com.example.account_book.data.user.CategoryType
import com.example.account_book.data.user.SyncEntityType
import com.example.account_book.network.model.v5.BudgetResponseDto
import com.example.account_book.network.model.v5.TransactionResponseDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test
import java.util.UUID

class CompleteSnapshotValidatorTest {
    private val validator = CompleteSnapshotValidator()
    private val transactionRequest = SnapshotRequestIdentity(USER_ID, 7L, SyncEntityType.TRANSACTION, PERSONAL)
    private val budgetRequest = SnapshotRequestIdentity(USER_ID, 7L, SyncEntityType.BUDGET, PERSONAL)
    private val categories = mapOf(CATEGORY to CategoryType.EXPENSE)

    @Test
    fun acceptsServerFractionalSecondsAndRejectsMalformedCreationTime() {
        val snapshot = validator.validateTransactions(
            listOf(transaction().copy(createdAt = "2026-09-09T08:59:08.95563Z")),
            transactionRequest,
            categories,
        )
        assertEquals(java.time.Instant.parse("2026-09-09T08:59:08.955630Z"), snapshot.items.single().createdAt)
        assertThrows(IllegalArgumentException::class.java) {
            validator.validateTransactions(
                listOf(transaction().copy(createdAt = "not-a-timestamp")),
                transactionRequest,
                categories,
            )
        }
    }

    @Test
    fun validatesACompleteTransactionAndBudgetSnapshot() {
        val transactions = validator.validateTransactions(listOf(transaction()), transactionRequest, categories)
        val budgets = validator.validateBudgets(listOf(budget()), budgetRequest, categories.keys)

        assertEquals(1, transactions.items.size)
        assertEquals(41L, transactions.items.single().remoteId)
        assertEquals(1, budgets.items.size)
        assertEquals(123_45L, budgets.items.single().limitCents)
    }

    @Test
    fun rejectsWrongScopeInvalidFieldsAndDuplicateRemoteIdentity() {
        assertThrows(IllegalArgumentException::class.java) {
            validator.validateTransactions(listOf(transaction()), transactionRequest, emptyMap())
        }
        assertThrows(IllegalArgumentException::class.java) {
            validator.validateBudgets(listOf(budget()), budgetRequest, emptySet())
        }
        assertThrows(IllegalArgumentException::class.java) {
            validator.validateTransactions(
                listOf(transaction(), transaction()),
                transactionRequest,
                categories,
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            validator.validateTransactions(
                listOf(transaction(bookKey = "shared:blocked")),
                transactionRequest,
                categories,
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            validator.validateTransactions(
                listOf(transaction(amountCents = 0L)),
                transactionRequest,
                categories,
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            validator.validateBudgets(listOf(budget(categoryCode = "missing")), budgetRequest, categories.keys)
        }
    }

    @Test
    fun rejectsEntityTypeMismatchAndExposesNoIdentityOrAmounts() {
        assertThrows(IllegalArgumentException::class.java) {
            validator.validateTransactions(listOf(transaction()), budgetRequest, categories)
        }
        val snapshot = validator.validateTransactions(listOf(transaction()), transactionRequest, categories)
        listOf(
            PullAuthenticationState(USER_ID, 7L).toString(),
            transactionRequest.toString(),
            snapshot.toString(),
            snapshot.items.single().toString(),
        ).forEach {
            assertFalse(it.contains(USER_ID))
            assertFalse(it.contains("12345"))
            assertFalse(it.contains(CLIENT_ID))
        }
    }

    @Test
    fun rejectsDuplicateClientBudgetIdentityAndContradictoryCategoryType() {
        val sameClient = transaction().copy(id = 42L)
        assertThrows(IllegalArgumentException::class.java) {
            validator.validateTransactions(listOf(transaction(), sameClient), transactionRequest, categories)
        }
        assertThrows(IllegalArgumentException::class.java) {
            validator.validateTransactions(listOf(transaction().copy(type = "INCOME")), transactionRequest, categories)
        }
        assertThrows(IllegalArgumentException::class.java) {
            validator.validateBudgets(listOf(budget(), budget()), budgetRequest, categories.keys)
        }
        assertThrows(IllegalArgumentException::class.java) {
            validator.validateBudgets(
                listOf(budget().copy(spentCents = 1_000_000_000_000L)),
                budgetRequest,
                categories.keys,
            )
        }
    }

    private fun transaction(
        bookKey: String = PERSONAL,
        amountCents: Long = 12_345L,
    ) = TransactionResponseDto(
        id = 41L,
        bookKey = bookKey,
        clientTransactionId = UUID.fromString(CLIENT_ID),
        amountCents = amountCents,
        categoryCode = CATEGORY,
        categoryName = "Food",
        type = "EXPENSE",
        remark = null,
        merchant = "Merchant",
        date = "2026-08-27",
        createdAt = "2026-08-27T00:00:00Z",
        version = 3L,
        lastMutationId = UUID.fromString(MUTATION_ID),
    )

    private fun budget(categoryCode: String = CATEGORY) = BudgetResponseDto(
        bookKey = PERSONAL,
        categoryCode = categoryCode,
        limitCents = 123_45L,
        spentCents = 23_45L,
        version = 2L,
        lastMutationId = UUID.fromString(MUTATION_ID),
    )

    private companion object {
        const val USER_ID = "2580101"
        const val CLIENT_ID = "00000000-0000-4000-8000-000000000802"
        const val MUTATION_ID = "00000000-0000-4000-8000-000000000803"
        const val PERSONAL = "personal"
        const val CATEGORY = "expense.food"
    }
}
