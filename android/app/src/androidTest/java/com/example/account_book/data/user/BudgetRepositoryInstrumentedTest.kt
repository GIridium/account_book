package com.example.account_book.data.user

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.account_book.data.user.entity.CategoryEntity
import com.example.account_book.di.UserSessionComponent
import com.example.account_book.domain.budget.BudgetChange
import com.example.account_book.domain.budget.BudgetDraft
import com.example.account_book.domain.money.MoneyCents
import com.example.account_book.domain.transaction.NewTransaction
import com.example.account_book.domain.transaction.TransactionChange
import kotlinx.coroutines.*
import org.junit.*
import org.junit.runner.RunWith
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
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
    @Test fun budgetSpentTracksLocalExpenseCreateAmountUpdateAndDelete()=runBlocking{
        val f=fixture(USER_C,ids(21,22));val transactions=TransactionRepository(f.component,ids(31,32,33,34,35,36))
        f.repo.create(BudgetDraft(categoryCode=CAT,limitCents=10_000))
        Assert.assertEquals(0L,f.repo.list().single().spentCents)
        val created=transactions.create(NewTransaction(amount=MoneyCents.fromCents(2_500),categoryCode=CAT,type=CategoryType.EXPENSE,remark=null,merchant=null,occurredOn=LocalDate.of(2026,9,16)))
        Assert.assertEquals(2_500L,f.repo.list().single().spentCents)
        transactions.update(created.localId,0,TransactionChange(amount=MoneyCents.fromCents(4_000),categoryCode=CAT,type=CategoryType.EXPENSE,remark=null,merchant=null,occurredOn=LocalDate.of(2026,9,16)))
        val updated=f.repo.list().single();Assert.assertEquals(4_000L,updated.spentCents)
        val summary=com.example.account_book.ui.business.ProductBookPresentation.budgets(listOf(updated));Assert.assertEquals(6_000L,summary.remainingCents);Assert.assertEquals(0.4f,com.example.account_book.ui.business.ProductBookPresentation.budgetProgress(updated.spentCents,updated.limitCents))
        transactions.delete(created.localId,0)
        Assert.assertEquals(0L,f.repo.list().single().spentCents)
    }
    @Test fun monthlyBoundariesEditsRolloverAndLegacyIncome()=runBlocking {
        val f=fixture(USER_C,UUID::randomUUID)
        val transactions=TransactionRepository(f.component)
        val clock=object:Clock(){
            var now=Instant.parse("2026-08-31T16:00:00Z")
            override fun instant()=now
            override fun getZone()=ZoneId.of("America/Los_Angeles")
            override fun withZone(zone:ZoneId):Clock=Clock.fixed(now,zone)
        }
        val repo=BudgetRepository(f.component,clock=clock)
        f.db.categories().insert(CategoryEntity("expense.transport","Transport",CategoryType.EXPENSE,null,true,1))
        f.db.categories().insert(CategoryEntity("income.salary","Salary",CategoryType.INCOME,null,true,1))
        repo.create(BudgetDraft(categoryCode=CAT,limitCents=3_000))
        suspend fun create(cents:Long,date:LocalDate,code:String=CAT,type:CategoryType=CategoryType.EXPENSE)=transactions.create(NewTransaction(amount=MoneyCents.fromCents(cents),categoryCode=code,type=type,remark=null,merchant=null,occurredOn=date))
        create(1_000,LocalDate.of(2026,8,31))
        val current=create(2_500,LocalDate.of(2026,9,1))
        create(4_000,LocalDate.of(2026,10,1))
        create(9_000,LocalDate.of(2026,9,1),"income.salary",CategoryType.INCOME)
        Assert.assertEquals(java.time.YearMonth.of(2026,9),repo.currentMonth())
        suspend fun spent(value:Long){val b=repo.list().first{it.categoryCode==CAT};Assert.assertEquals(value,b.spentCents);Assert.assertEquals(3_000L,b.limitCents);Assert.assertEquals(0L,b.serverVersion)}
        spent(2_500)
        suspend fun change(cents:Long,code:String=CAT,date:LocalDate=LocalDate.of(2026,9,1))=transactions.update(current.localId,0,TransactionChange(amount=MoneyCents.fromCents(cents),categoryCode=code,type=CategoryType.EXPENSE,remark=null,merchant=null,occurredOn=date))
        change(4_000);spent(4_000)
        change(4_000,"expense.transport");spent(0)
        change(4_000,date=LocalDate.of(2026,8,31));spent(0)
        change(4_000);spent(4_000)
        val entity=requireNotNull(f.db.transactions().findByLocalId(current.localId))
        f.db.transactions().update(entity.copy(remoteId=91,serverVersion=1,syncState=UserSyncState.SYNCED))
        f.db.syncOperations().findByBook("personal").filter{it.entityLocalId==current.localId.toString()}.forEach{f.db.syncOperations().deleteByOperationId(it.operationId)}
        transactions.delete(current.localId,1);spent(0)
        Assert.assertEquals(UserSyncState.PENDING_DELETE,f.db.transactions().findByLocalId(current.localId)?.syncState)
        clock.now=Instant.parse("2026-09-30T16:00:00Z");spent(4_000)
        Assert.assertEquals(4,f.db.transactions().findByBook("personal").size)
        Assert.assertThrows(IllegalStateException::class.java){runBlocking{repo.create(BudgetDraft(categoryCode="income.salary",limitCents=100))}}
        f.db.budgets().insert(com.example.account_book.data.user.entity.BudgetEntity("personal","income.salary",100,0,1,UUID.randomUUID(),UserSyncState.SYNCED))
        Assert.assertEquals(2,repo.list().size)
        repo.delete("income.salary",1)
        Assert.assertEquals(UserSyncState.PENDING_DELETE,f.db.budgets().find("personal","income.salary")?.syncState)
    }
    private suspend fun fixture(user:String,ids:()->UUID,observer:BudgetWriteObserver=BudgetWriteObserver.NONE):F{val rt=runtime?:UserDatabaseManager.createForInstrumentation(context,INSTALL).also{runtime=it};users+=user;val h=rt.manager.open(user);val db=h.database();db.categories().insert(CategoryEntity(CAT,"Food",CategoryType.EXPENSE,null,true,1));val c=UserSessionComponent(user,h,CoroutineScope(SupervisorJob()+Dispatchers.Default)).also{components+=it};return F(c,BudgetRepository(c,ids,observer,Clock.fixed(Instant.parse("2026-09-16T00:00:00Z"),ZoneId.of("UTC"))),db)}
    private fun ids(vararg n:Int):()->UUID{val q=ArrayDeque(n.map{UUID.fromString("00000000-0000-4000-8000-"+it.toString().padStart(12,'0'))});return{q.removeFirst()}}
    private class F(val component:UserSessionComponent,val repo:BudgetRepository,val db:UserDatabase)
    companion object{const val INSTALL="00000000-0000-4000-8000-000000000301";const val USER_A="2530101";const val USER_B="2530102";const val USER_C="2530103";const val CAT="expense.food"}
}
