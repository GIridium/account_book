package com.example.app.auth

import com.example.app.model.AccountStatus
import com.example.app.model.AuthChallengeEntity
import com.example.app.model.AuthChallengeType
import com.example.app.model.AuthSessionEntity
import com.example.app.model.BillEntity
import com.example.app.model.BudgetEntity
import com.example.app.model.CategoryEntity
import com.example.app.model.MemberRole
import com.example.app.model.UserEntity
import com.example.app.repository.AuthChallengeRepository
import com.example.app.repository.AuthSessionRepository
import com.example.app.repository.BillRepository
import com.example.app.repository.BudgetRepository
import com.example.app.repository.CategoryRepository
import com.example.app.repository.RefreshTokenRepository
import com.example.app.repository.UserRepository
import com.example.app.service.AuthenticationStateCleanupBatch
import com.example.app.support.PostgresIntegrationTest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.sql.Timestamp
import java.util.UUID
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.mock

@PostgresIntegrationTest
class Bug02PendingVerificationCleanupIntegrationTest {
    @Autowired private lateinit var users: UserRepository
    @Autowired private lateinit var challenges: AuthChallengeRepository
    @Autowired private lateinit var sessions: AuthSessionRepository
    @Autowired private lateinit var bills: BillRepository
    @Autowired private lateinit var budgets: BudgetRepository
    @Autowired private lateinit var categories: CategoryRepository
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var transactionTemplate: TransactionTemplate
    @Autowired private lateinit var transactionManager: PlatformTransactionManager

    private lateinit var cleanupBatch: AuthenticationStateCleanupBatch
    private lateinit var cleanupTransaction: TransactionTemplate
    private val testUserIds = linkedSetOf<Long>()
    private val testSharedBookIds = linkedSetOf<Long>()

    @BeforeEach
    fun createIsolatedCleanupBatch() {
        val noTokenCandidates = mock(RefreshTokenRepository::class.java)
        val noSessionCandidates = mock(AuthSessionRepository::class.java)
        doReturn(emptyList<com.example.app.model.RefreshTokenEntity>())
            .`when`(noTokenCandidates)
            .findExpiredForCleanup(HISTORICAL_NOW, CLEANUP_BATCH_SIZE)
        doReturn(emptyList<AuthSessionEntity>())
            .`when`(noSessionCandidates)
            .findCleanupCandidates(HISTORICAL_NOW, CLEANUP_BATCH_SIZE)
        cleanupBatch = AuthenticationStateCleanupBatch(
            refreshTokens = noTokenCandidates,
            sessions = noSessionCandidates,
            users = users,
            challenges = challenges,
            clock = Clock.fixed(HISTORICAL_NOW, ZoneOffset.UTC),
        )
        cleanupTransaction = TransactionTemplate(transactionManager).apply {
            propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW
        }
    }

    @AfterEach
    fun cleanTestOwnedResources() {
        transactionTemplate.executeWithoutResult {
            testSharedBookIds.forEach { sharedBookId ->
                jdbc.update("DELETE FROM shared_book_members WHERE shared_book_id = ?", sharedBookId)
                jdbc.update("DELETE FROM shared_books WHERE id = ?", sharedBookId)
            }
            testUserIds.forEach { userId ->
                jdbc.update("DELETE FROM bills WHERE user_id = ?", userId)
                jdbc.update("DELETE FROM budgets WHERE user_id = ?", userId)
                jdbc.update("DELETE FROM categories WHERE user_id = ?", userId)
                jdbc.update("DELETE FROM saving_goals WHERE user_id = ?", userId)
                jdbc.update("DELETE FROM shared_book_members WHERE user_id = ?", userId)
                jdbc.update(
                    "DELETE FROM refresh_tokens WHERE session_id IN (SELECT id FROM auth_sessions WHERE user_id = ?)",
                    userId,
                )
                jdbc.update("DELETE FROM auth_sessions WHERE user_id = ?", userId)
                jdbc.update("DELETE FROM auth_challenges WHERE user_id = ?", userId)
                jdbc.update("DELETE FROM users WHERE id = ?", userId)
            }
        }
        testSharedBookIds.clear()
        testUserIds.clear()
    }

    @Test
    fun `expired pending verification cleanup deletes only users without authentication or business ownership`() {
        val now = HISTORICAL_NOW
        val eligible = pendingUser("eligible", now)
        challengeFor(eligible, now)

        val sessionOwner = pendingUser("session", now)
        sessions.saveAndFlush(
            AuthSessionEntity(
                user = sessionOwner,
                deviceIdHash = ByteArray(32) { 2 },
                deviceName = "bug02-session",
                createdAt = now.minus(2, ChronoUnit.HOURS),
                lastUsedAt = now.minus(2, ChronoUnit.HOURS),
                expiresAt = now.plus(1, ChronoUnit.DAYS),
            ),
        )

        val systemCategory = categories.findByCode("expense.food") ?: error("missing system category")
        val billOwner = pendingUser("bill", now)
        bills.saveAndFlush(
            BillEntity(
                amount = BigDecimal.ONE,
                category = systemCategory,
                billDate = LocalDate.of(2026, 9, 1),
                user = billOwner,
                clientTransactionId = UUID.randomUUID(),
                lastMutationId = UUID.randomUUID(),
            ),
        )

        val budgetOwner = pendingUser("budget", now)
        budgets.saveAndFlush(
            BudgetEntity(
                categoryName = "Food",
                categoryCode = "expense.food",
                limitAmount = BigDecimal.TEN,
                user = budgetOwner,
                clientTransactionId = UUID.randomUUID(),
                lastMutationId = UUID.randomUUID(),
            ),
        )

        val categoryOwner = pendingUser("category", now)
        val customCategory = categories.saveAndFlush(
            CategoryEntity(
                name = "bug02-custom-${UUID.randomUUID()}",
                code = "user.${UUID.randomUUID()}",
                user = categoryOwner,
            ),
        )

        val savingGoalOwner = pendingUser("saving-goal", now)
        jdbc.update(
            """
            INSERT INTO saving_goals (name, target_amount, current_amount, deadline, user_id, created_at)
            VALUES (?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            "bug02-saving-goal",
            BigDecimal.TEN,
            BigDecimal.ZERO,
            LocalDate.of(2026, 12, 31),
            requireNotNull(savingGoalOwner.id),
            Timestamp.from(now),
        )

        val sharedCreator = pendingUser("shared-creator", now)
        val sharedBook = jdbc.queryForObject(
            """
            INSERT INTO shared_books (name, invite_code, creator_id, created_at)
            VALUES (?, ?, ?, ?)
            RETURNING id
            """.trimIndent(),
            Long::class.java,
            "bug02-shared-book",
            UUID.randomUUID().toString().replace("-", "").take(10),
            requireNotNull(sharedCreator.id),
            Timestamp.from(now),
        ) ?: error("shared book insert did not return an id")
        testSharedBookIds += sharedBook

        val sharedMember = pendingUser("shared-member", now)
        jdbc.update(
            """
            INSERT INTO shared_book_members (shared_book_id, user_id, role, joined_at)
            VALUES (?, ?, ?, ?)
            """.trimIndent(),
            sharedBook,
            requireNotNull(sharedMember.id),
            MemberRole.EDITOR.name,
            Timestamp.from(now),
        )

        assertCleanupOwnership(expectedDeletedUserIds = setOf(requireNotNull(eligible.id)))
        val cleanupResult = runCleanupBatch()

        assertEquals(1, cleanupResult.deletedPendingUsers)
        assertFalse(users.existsById(requireNotNull(eligible.id)))
        assertTrue(challenges.findAll().none { it.user.id == eligible.id })

        listOf(sessionOwner, billOwner, budgetOwner, categoryOwner, savingGoalOwner, sharedCreator, sharedMember)
            .forEach { protected -> assertTrue(users.existsById(requireNotNull(protected.id))) }
        assertEquals(requireNotNull(categoryOwner.id), categories.findById(requireNotNull(customCategory.id)).orElseThrow().user?.id)
        assertTrue(jdbc.queryForObject("SELECT COUNT(*) FROM shared_books WHERE id = ?", Int::class.java, sharedBook) == 1)
        assertTrue(
            jdbc.queryForObject(
                "SELECT COUNT(*) FROM shared_book_members WHERE shared_book_id = ? AND user_id = ?",
                Int::class.java,
                sharedBook,
                requireNotNull(sharedMember.id),
            ) == 1,
        )
    }

    private fun pendingUser(label: String, now: Instant): UserEntity {
        val suffix = UUID.randomUUID().toString().replace("-", "")
        return users.saveAndFlush(
            UserEntity(
                username = "bug02-$label-$suffix".take(50),
                usernameNormalized = "bug02-$label-$suffix".take(50),
                email = "bug02-$label-$suffix@example.test",
                emailNormalized = "bug02-$label-$suffix@example.test",
                passwordHash = "test-hash",
                accountStatus = AccountStatus.PENDING_VERIFICATION,
                passwordChangedAt = now.minus(2, ChronoUnit.HOURS),
                createdAt = now.minus(2, ChronoUnit.HOURS),
                updatedAt = now.minus(2, ChronoUnit.HOURS),
            ),
        ).also { testUserIds += requireNotNull(it.id) }
    }

    private fun challengeFor(user: UserEntity, now: Instant) {
        challenges.saveAndFlush(
            AuthChallengeEntity(
                user = user,
                type = AuthChallengeType.EMAIL_VERIFICATION,
                codeMac = ByteArray(32) { 3 },
                createdAt = now.minus(1, ChronoUnit.HOURS),
                expiresAt = now.plus(1, ChronoUnit.HOURS),
                lastSentAt = now.minus(1, ChronoUnit.HOURS),
            ),
        )
    }

    private fun assertCleanupOwnership(expectedDeletedUserIds: Set<Long>) {
        val candidateIds = requireNotNull(transactionTemplate.execute {
            users.findPendingVerificationCleanupCandidates(HISTORICAL_CUTOFF, CLEANUP_BATCH_SIZE)
                .map { requireNotNull(it.id) }
                .toSet()
        })
        assertTrue(candidateIds.size < CLEANUP_BATCH_SIZE, "candidate preflight reached the batch limit")
        assertTrue(candidateIds == expectedDeletedUserIds, "candidate preflight ownership mismatch")
    }

    private fun runCleanupBatch(): AuthenticationStateCleanupBatch.CleanupResult =
        requireNotNull(cleanupTransaction.execute { cleanupBatch.cleanBatch() })

    private companion object {
        val HISTORICAL_NOW: Instant = Instant.parse("2000-01-01T00:00:00Z")
        val HISTORICAL_CUTOFF: Instant = HISTORICAL_NOW.minus(1, ChronoUnit.HOURS)
        const val CLEANUP_BATCH_SIZE = 100
    }
}
