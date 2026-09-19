package com.example.account_book.ui

import com.example.account_book.data.user.CategoryType
import com.example.account_book.data.user.UserSyncState
import com.example.account_book.domain.money.MoneyCents
import com.example.account_book.domain.transaction.NewTransaction
import com.example.account_book.domain.transaction.Transaction
import com.example.account_book.domain.transaction.TransactionChange
import com.example.account_book.ui.business.ProductBookPresentation
import com.example.account_book.ui.business.StatisticsPresentation
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class TransactionFormIntegrationTest {
    private val draft = NewTransaction(amount = MoneyCents.fromCents(1234), categoryCode = "expense.food", type = CategoryType.EXPENSE, remark = "keep draft", merchant = null, occurredOn = LocalDate.of(2026, 9, 18))
    private fun entry(version: Long = 7, state: UserSyncState = UserSyncState.SYNCED, remoteId: Long? = 42, remark: String? = draft.remark) = Transaction(
        UUID(0, 42), remoteId, "personal", UUID(0, 43), draft.amount, draft.categoryCode, draft.type,
        remark, null, draft.occurredOn, version, state,
    )

    @Test fun delayedLocalSaveClosesOnlyAfterReloadAndRejectsRepeatedClicks() = runTest {
        val gate = CompletableDeferred<Unit>()
        var busy = false
        var open = true
        var writes = 0
        var reads = 0
        var message: String? = null
        var rows = emptyList<Transaction>()
        var visibleRows = emptyList<Transaction>()
        val order = mutableListOf<String>()
        val flow = TransactionFormSubmission(this, { busy }, { busy = it },
            persist = { captured, value ->
                persistTransactionForm(captured, value, create = {
                    writes++; gate.await(); entry().also { rows = listOf(it); order += "commit" }
                }, find = { error("unexpected lookup") }, update = { _, _, _ -> error("unexpected edit") })
            },
            reload = { assertTrue(busy); reads++; visibleRows = rows; order += "reload" },
            localWrite = { order += "sync-request" }, notice = { message = it },
        )
        val close = { assertEquals(rows, visibleRows); open = false; order += "close"; Unit }
        flow.save(null, draft, close)
        assertTrue(busy)
        flow.save(null, draft, close)
        runCurrent()
        assertTrue(open); assertEquals(1, writes); assertEquals(0, reads)
        flow.save(null, draft, close)
        gate.complete(Unit); runCurrent()
        assertFalse(open); assertFalse(busy); assertEquals(1, writes); assertEquals(1, reads)
        assertEquals(listOf("commit", "sync-request", "reload", "close"), order)
        assertEquals("已保存到本机", message)
        assertEquals(1234L, ProductBookPresentation.home(visibleRows).expenseCents)
        val statistics = StatisticsPresentation.summarize(visibleRows + entry(state = UserSyncState.PENDING_DELETE), emptyList(), YearMonth.of(2026, 9))
        assertEquals(1234L, statistics.expenseCents)
        assertEquals("分类暂不可用", statistics.expenseByCategory.single().name)
        assertEquals("分类暂不可用", statistics.categoryName(draft.categoryCode))
        assertEquals("分类暂不可用", statistics.categoryName("unknown.category"))
    }

    @Test fun failedWriteKeepsDraftAndCanRetryWithoutDuplicateSubmission() = runTest {
        var busy = false; var open = true; var attempts = 0; var reloads = 0
        var message: String? = null
        val seen = mutableListOf<NewTransaction>()
        val flow = TransactionFormSubmission(this, { busy }, { busy = it },
            persist = { _, value -> seen += value; attempts++; if (attempts == 1) error("local failure") },
            reload = { reloads++ }, localWrite = {}, notice = { message = it })
        flow.save(null, draft) { open = false }
        flow.save(null, draft) { open = false }
        runCurrent()
        assertTrue(open); assertFalse(busy); assertEquals(0, reloads)
        assertEquals("保存未完成，请重试", message)
        flow.save(null, draft) { open = false }; runCurrent()
        assertFalse(open); assertEquals(listOf(draft, draft), seen); assertEquals(1, reloads)
    }

    @Test fun reloadFailureAfterCommitClosesWithoutOfferingDuplicateCreateRetry() = runTest {
        var busy = false; var open = true; var message: String? = null; var writes = 0
        val flow = TransactionFormSubmission(this, { busy }, { busy = it },
            persist = { _, _ -> writes++ }, reload = { error("read failed") }, localWrite = {}, notice = { message = it })
        flow.save(null, draft) { open = false }; runCurrent()
        assertEquals(1, writes); assertFalse(open); assertFalse(busy)
        assertEquals("已保存到本机，列表刷新未完成，请下拉刷新", message)
    }

    @Test fun editKeepsCapturedIdentityAndVersionWhenCurrentRowChanges() = runTest {
        val captured = entry()
        val changed = entry(version = 9)
        var received: Triple<UUID, Long, TransactionChange>? = null
        persistTransactionForm(captured, draft, create = { error("must update") },
            find = { assertEquals(captured.localId, it); changed },
            update = { id, version, change -> received = Triple(id, version, change); changed })
        assertEquals(captured.localId, received!!.first)
        assertEquals(7L, received!!.second)
        assertEquals(draft.occurredOn, received!!.third.occurredOn)
        assertEquals(draft.amount, received!!.third.amount)
    }

    @Test fun onlyExactPendingCreateConfirmationUsesVersionOne() = runTest {
        val captured = entry(0, UserSyncState.PENDING_CREATE, remoteId = null)
        suspend fun versionFor(current: Transaction): Long {
            var version = -1L
            persistTransactionForm(captured, draft, create = { error("must update") }, find = { current },
                update = { id, expected, _ -> assertEquals(captured.localId, id); version = expected; current })
            return version
        }
        assertEquals(1L, versionFor(entry(1)))
        assertEquals(0L, versionFor(entry(1, remark = "changed elsewhere")))
        assertEquals(0L, versionFor(entry(2)))
    }
}
