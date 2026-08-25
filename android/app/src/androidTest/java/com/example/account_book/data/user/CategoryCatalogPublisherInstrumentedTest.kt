package com.example.account_book.data.user
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.account_book.di.UserSessionComponent
import com.example.account_book.domain.category.Category
import kotlinx.coroutines.*
import org.junit.*
import org.junit.runner.RunWith
@RunWith(AndroidJUnit4::class)
class CategoryCatalogPublisherInstrumentedTest{
 private val context=InstrumentationRegistry.getInstrumentation().targetContext;private var rt:UserDatabaseInstrumentationRuntime?=null;private val users=linkedSetOf<String>();private val components=mutableListOf<UserSessionComponent>()
 @After fun cleanup(){runBlocking{components.forEach{runCatching{it.blockNewReferencesAndStopScope()};runCatching{it.clearReferences()}};rt?.clearInstrumentationResources(users)}}
 @Test fun completePublishMakesMissingRowsInactiveAndFailureKeepsPreviousCatalog()=runBlocking{val db=open(USER_A);val publisher=CategoryCatalogPublisher();publisher.publish(db,listOf(cat("expense.food"),cat("expense.travel")),10);publisher.publish(db,listOf(cat("expense.food")),20);Assert.assertTrue(db.categories().findByCode("expense.food")!!.isActive);Assert.assertFalse(db.categories().findByCode("expense.travel")!!.isActive)
  val failing=CategoryCatalogPublisher(CategoryPublishObserver{throw IllegalStateException("INJECTED")});Assert.assertThrows(Exception::class.java){runBlocking{failing.publish(db,listOf(cat("expense.new")),30)}};Assert.assertNull(db.categories().findByCode("expense.new"));Assert.assertTrue(db.categories().findByCode("expense.food")!!.isActive);Unit}
 @Test fun switchedUserRevokesOldCatalogAccess()=runBlocking{val db=open(USER_B);CategoryCatalogPublisher().publish(db,listOf(cat("expense.food")),1);val component=components.last();component.blockNewReferencesAndStopScope();component.clearReferences();Assert.assertThrows(Exception::class.java){component.databaseHandle()};Unit}
 private suspend fun open(user:String):UserDatabase{val r=rt?:UserDatabaseManager.createForInstrumentation(context,INSTALL).also{rt=it};users+=user;val h=r.manager.open(user);components+=UserSessionComponent(user,h,CoroutineScope(SupervisorJob()+Dispatchers.Default));return h.database()}
 private fun cat(code:String)=Category(code,code,CategoryType.EXPENSE,null,true)
 companion object{const val INSTALL="00000000-0000-4000-8000-000000000311";const val USER_A="00000000-0000-4000-8000-000000000312";const val USER_B="00000000-0000-4000-8000-000000000313"}
}
