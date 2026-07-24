package com.example.app.model

import jakarta.persistence.*
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

@Entity
@Table(
    name = "bills",
    uniqueConstraints = [
        UniqueConstraint(
            name = "uq_bills_user_client_transaction",
            columnNames = ["user_id", "client_transaction_id"],
        ),
    ],
)
class BillEntity(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long? = null,

    @Column(precision = 12, scale = 2, nullable = false)
    var amount: BigDecimal,

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "category_id", nullable = false)
    var category: CategoryEntity,

    @Column(name = "bill_date", nullable = false)
    var billDate: LocalDate,

    @Column(length = 255)
    var remark: String? = null,

    @Column(length = 100)
    var merchant: String? = null,

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id", nullable = false)
    var user: UserEntity,

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "shared_book_id")
    var sharedBook: SharedBookEntity? = null,

    @Column(name = "client_transaction_id", nullable = false, updatable = false)
    val clientTransactionId: UUID = UUID.randomUUID(),

    @Column(name = "book_key", length = 32, nullable = false, updatable = false)
    val bookKey: String = "personal",

    @Column(nullable = false)
    var version: Long = 1,

    @Column(name = "last_mutation_id", nullable = false)
    var lastMutationId: UUID = UUID.randomUUID(),

    @Column(name = "created_at", nullable = false, updatable = false)
    val createdAt: Instant = Instant.now()
) {
    fun toTransaction(): Transaction {
        return Transaction(
            id = id!!,
            bookKey = bookKey,
            clientTransactionId = clientTransactionId,
            amount = amount,
            categoryId = category.id!!,
            categoryCode = category.code,
            categoryName = category.name,
            type = category.type,
            remark = remark,
            merchant = merchant,
            date = billDate,
            createdAt = createdAt,
            version = version,
            lastMutationId = lastMutationId,
        )
    }
}
