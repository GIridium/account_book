package com.example.app.model

import jakarta.persistence.*
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

@Entity
@Table(
    name = "budgets",
    uniqueConstraints = [
        UniqueConstraint(
            name = "uq_budgets_user_category_code",
            columnNames = ["user_id", "category_code"],
        ),
        UniqueConstraint(
            name = "uq_budgets_user_client_transaction",
            columnNames = ["user_id", "client_transaction_id"],
        ),
    ],
)
class BudgetEntity(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long? = null,

    @Column(name = "category_name", length = 50, nullable = false)
    val categoryName: String,

    @Column(name = "category_code", length = 64, nullable = false, updatable = false)
    val categoryCode: String = categoryName,

    @Column(name = "limit_amount", precision = 12, scale = 2, nullable = false)
    var limitAmount: BigDecimal,

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    val user: UserEntity,

    @Column(name = "client_transaction_id", nullable = false, updatable = false)
    val clientTransactionId: UUID = UUID.randomUUID(),

    @Column(name = "book_key", length = 32, nullable = false, updatable = false)
    val bookKey: String = "personal",

    @Column(nullable = false)
    var version: Long = 1,

    @Column(name = "last_mutation_id", nullable = false)
    var lastMutationId: UUID = UUID.randomUUID(),

    @Column(name = "created_at", nullable = false, updatable = false)
    val createdAt: Instant = Instant.now(),

    @Column(name = "updated_at")
    var updatedAt: Instant? = null
) {
    fun toBudget() = Budget(
        bookKey = bookKey,
        categoryCode = categoryCode,
        limit = limitAmount,
        version = version,
        lastMutationId = lastMutationId,
    )
}

