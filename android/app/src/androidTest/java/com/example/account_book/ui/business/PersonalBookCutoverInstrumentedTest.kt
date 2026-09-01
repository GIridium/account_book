package com.example.account_book.ui.business
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.account_book.data.user.*
import com.example.account_book.di.UserSessionComponent
import com.example.account_book.network.api.BusinessApi
import com.example.account_book.ui.theme.AccountBookTheme
import kotlinx.coroutines.*
import org.junit.*
import org.junit.runner.RunWith
import retrofit2.Response
import com.example.account_book.network.model.v5.CategoryResponseDto
import java.lang.reflect.Proxy
@RunWith(AndroidJUnit4::class)
class PersonalBookCutoverInstrumentedTest{
 @get:Rule val compose=createComposeRule();private val context=InstrumentationRegistry.getInstrumentation().targetContext;private lateinit var rt:UserDatabaseInstrumentationRuntime;private lateinit var component:UserSessionComponent
 @After fun cleanup()=runBlocking{component.blockNewReferencesAndStopScope();rt.manager.close();component.clearReferences();rt.clearInstrumentationResources(setOf(USER))}
 @Test fun personalUiUsesOnlyNewRepositoriesAndHidesUnimplementedEntries()=runBlocking{val api=Proxy.newProxyInstance(BusinessApi::class.java.classLoader,arrayOf(BusinessApi::class.java)){_,method,_->if(method.name=="getCategories")Response.success(listOf(CategoryResponseDto("expense.food","Food","EXPENSE",null)))else error("UNEXPECTED_API") } as BusinessApi
  rt=UserDatabaseManager.createForInstrumentation(context,INSTALL);val h=rt.manager.open(USER);component=UserSessionComponent(USER,h,CoroutineScope(SupervisorJob()+Dispatchers.Default));val runtime=component.personalBookRuntime(api){USER}
  compose.setContent{AccountBookTheme(dynamicColor=false){PersonalBookRoot(runtime){}}};compose.onAllNodesWithText("首页",substring=false).assertCountEquals(2);compose.onNodeWithText("记一笔").assertIsDisplayed();compose.onNodeWithText("账目",substring=false).performClick();compose.onNodeWithText("新增账目").assertIsDisplayed();compose.onNodeWithText("预算",substring=false).performClick();compose.onNodeWithText("设置预算").assertIsDisplayed();compose.onNodeWithText("我的",substring=false).performClick();compose.onNodeWithText("账户设置").assertIsDisplayed();listOf("AI","共享账本","添加账本","同步成功").forEach{compose.onAllNodesWithText(it,substring=true).assertCountEquals(0)}
 }
 companion object{const val INSTALL="00000000-0000-4000-8000-000000000321";const val USER="2561801"}
}
