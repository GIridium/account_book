package com.example.account_book.cutover

import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File

class LegacyPersistenceSourceBanTest {
    @Test fun plannedLegacyPersistenceAndNetworkSourcesAreAbsent() {
        val root = androidRoot()
        LEGACY.forEach { assertFalse("Legacy source remains: $it", File(root, "app/src/main/java/com/example/account_book/$it").exists()) }
    }

    private fun androidRoot(): File = generateSequence(File(System.getProperty("user.dir")).canonicalFile) { it.parentFile }
        .first { File(it, "app/src/main").isDirectory }

    private companion object { val LEGACY = listOf(
        "data/local/SyncState.kt", "data/local/dao/BudgetDao.kt", "data/local/dao/TransactionDao.kt",
        "data/local/entity/BudgetEntity.kt", "data/local/entity/TransactionEntity.kt", "data/mapper/Mappers.kt",
        "data/BudgetRepository.kt", "data/TransactionRepository.kt", "model/Budget.kt", "model/Category.kt",
        "model/Transaction.kt", "network/ApiService.kt", "network/RetrofitClient.kt",
        "network/model/NetworkTransaction.kt", "utils/Mapper.kt",
    ) }
}
