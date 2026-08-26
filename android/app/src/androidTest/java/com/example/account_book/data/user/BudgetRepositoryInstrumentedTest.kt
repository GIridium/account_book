package com.example.account_book.data.user

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.account_book.data.user.entity.CategoryEntity
import com.example.account_book.di.UserSessionComponent
import com.example.account_book.domain.budget.BudgetChange
import com.example.account_book.domain.budget.BudgetDraft
import kotlinx.coroutines.*
import org.junit.*
import org.junit.runner.RunWith
import java.util.ArrayDeque
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class BudgetRepositoryInstrumentedTest {
    private val context=InstrumentationRegistry.getInstrumentation().targetContext; private var runtime:UserDatabaseInstrumentationRuntime?=null;private val users=linkedSetOf<String>();private val components=mutableListOf<UserSessionComponent>()
    @After fun cleanup(){runBlocking{components.forEach{runCatching{it.blockNewReferencesAndStopScope()};runCatching{it.clearReferences()}};runtime?.clearInstrumentationResources(users)}}
    @Test fun budgetAndTransactionShareAtomicMonotonicOutboxAndStaleFails()=runBlocking{
        val f=fixture(USER_A,ids(1,2,3,4,5,6,7)); val budget=f.repo.create(BudgetDraft(categoryCode=CAT,limitCents=10000));Assert.assertEquals(10000,budget.limitCents)
        val first=f.db.syncOperations().findByBook("personal").single();Assert.assertEquals(1,first.sequence)
        f.repo.update(0,BudgetChange(categoryCode=CAT,limitCents=15000));val mergedCreate=f.db.syncOperations().findByBook("personal").single()
        Assert.assertEquals(first.operationId,mergedCreate.operationId);Assert.assertEquals(first.mutationId,mergedCreate.mutationId);Assert.assertEquals(first.sequence,mergedCreate.sequence);Assert.assertNotEquals(first.normalizedTargetState,mergedCreate.normalizedTargetState)
        f.repo.delete(CAT,0);Assert.assertTrue(f.repo.list().isEmpty());Assert.assertTrue(f.db.syncOperations().findByBook("personal").isEmpty())
        f.repo.create(BudgetDraft(categoryCode=CAT,limitCents=20000));val secondCreate=f.db.syncOperations().findByBook("personal").single();Assert.assertEquals(2,secondCreate.sequence)
        f.db.budgets().update(requireNotNull(f.db.budgets().find("personal",CAT)).copy(serverVersion=4,syncState=UserSyncState.SYNCED));f.db.syncOperations().deleteByOperationId(secondCreate.operationId)
        f.repo.update(4,BudgetChange(categoryCode=CAT,limitCents=25000));val firstUpdate=f.db.syncOperations().findByBook("personal").single();f.repo.update(4,BudgetChange(categoryCode=CAT,limitCents=30000));val mergedUpdate=f.db.syncOperations().findByBook("personal").single()
        Assert.assertEquals(firstUpdate.operationId,mergedUpdate.operationId);Assert.assertEquals(firstUpdate.mutationId,mergedUpdate.mutationId);Assert.assertEquals(firstUpdate.sequence,mergedUpdate.sequence)
        f.repo.delete(CAT,4);val mergedDelete=f.db.syncOperations().findByBook("personal").single();Assert.assertEquals(firstUpdate.operationId,mergedDelete.operationId);Assert.assertEquals(firstUpdate.sequence,mergedDelete.sequence);Assert.assertNotEquals(firstUpdate.mutationId,mergedDelete.mutationId);Assert.assertEquals(SyncOperationType.DELETE,mergedDelete.operationType)
        f.component.blockNewReferencesAndStopScope();f.component.clearReferences();Assert.assertThrows(Exception::class.java){runBlocking{f.repo.list()}};Unit
    }
    @Test fun entityAndOutboxFailuresRollbackTogether()=runBlocking{
        val observer=object:BudgetWriteObserver{override fun afterEntityWrite(){throw IllegalStateException("INJECTED")}};val f=fixture(USER_B,ids(11,12),observer)
        Assert.assertThrows(Exception::class.java){runBlocking{f.repo.create(BudgetDraft(categoryCode=CAT,limitCents=500))}}
        Assert.assertTrue(f.db.budgets().findByBook("personal").isEmpty());Assert.assertTrue(f.db.syncOperations().findByBook("personal").isEmpty());Unit
    }
    private suspend fun fixture(user:String,ids:()->UUID,observer:BudgetWriteObserver=BudgetWriteObserver.NONE):F{val rt=runtime?:UserDatabaseManager.createForInstrumentation(context,INSTALL).also{runtime=it};users+=user;val h=rt.manager.open(user);val db=h.database();db.categories().insert(CategoryEntity(CAT,"Food",CategoryType.EXPENSE,null,true,1));val c=UserSessionComponent(user,h,CoroutineScope(SupervisorJob()+Dispatchers.Default)).also{components+=it};return F(c,BudgetRepository(c,ids,observer),db)}
    private fun ids(vararg n:Int):()->UUID{val q=ArrayDeque(n.map{UUID.fromString("00000000-0000-4000-8000-"+it.toString().padStart(12,'0'))});return{q.removeFirst()}}
    private class F(val component:UserSessionComponent,val repo:BudgetRepository,val db:UserDatabase)
    companion object{const val INSTALL="00000000-0000-4000-8000-000000000301";const val USER_A="00000000-0000-4000-8000-000000000302";const val USER_B="00000000-0000-4000-8000-000000000303";const val CAT="expense.food"}
}
