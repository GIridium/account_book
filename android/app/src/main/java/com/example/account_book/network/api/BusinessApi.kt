package com.example.account_book.network.api

import com.example.account_book.network.model.v5.BudgetDeleteResponseDto
import com.example.account_book.network.model.v5.BudgetResponseDto
import com.example.account_book.network.model.v5.CategoryResponseDto
import com.example.account_book.network.model.v5.CreateTransactionRequestDto
import com.example.account_book.network.model.v5.SetBudgetRequestDto
import com.example.account_book.network.model.v5.TransactionResponseDto
import com.example.account_book.network.model.v5.UpdateTransactionRequestDto
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Query
import java.util.UUID

interface BusinessApi {
    @GET("api/transactions")
    suspend fun getTransactions(): Response<List<TransactionResponseDto>>

    @GET("api/transactions/{id}")
    suspend fun getTransaction(@Path("id") id: Long): Response<TransactionResponseDto>

    @POST("api/transactions")
    suspend fun createTransaction(@Body request: CreateTransactionRequestDto): Response<TransactionResponseDto>

    @PUT("api/transactions/{id}")
    suspend fun updateTransaction(
        @Path("id") id: Long,
        @Body request: UpdateTransactionRequestDto,
    ): Response<TransactionResponseDto>

    @DELETE("api/transactions/{id}")
    suspend fun deleteTransaction(
        @Path("id") id: Long,
        @Query("bookKey") bookKey: String,
        @Query("mutationId") mutationId: UUID,
        @Query("expectedVersion") expectedVersion: Long,
    ): Response<Unit>

    @GET("api/budgets")
    suspend fun getBudgets(): Response<List<BudgetResponseDto>>

    @POST("api/budgets")
    suspend fun setBudget(@Body request: SetBudgetRequestDto): Response<BudgetResponseDto>

    @DELETE("api/budgets/{categoryCode}")
    suspend fun deleteBudget(
        @Path("categoryCode") categoryCode: String,
        @Query("bookKey") bookKey: String,
        @Query("mutationId") mutationId: UUID,
        @Query("expectedVersion") expectedVersion: Long,
    ): Response<BudgetDeleteResponseDto>

    @GET("api/categories")
    suspend fun getCategories(): Response<List<CategoryResponseDto>>
}
