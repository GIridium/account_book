package com.example.app.controller

import com.example.app.dto.CreateTransactionRequest
import com.example.app.dto.DeleteMutationRequest
import com.example.app.dto.UpdateTransactionRequest
import com.example.app.model.Transaction
import com.example.app.service.TransactionService
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.*

@RestController
@RequestMapping("/api/transactions")
class TransactionController(
    private val service: TransactionService
) {
    @GetMapping
    fun list(): List<Transaction> = service.findAll()

    @GetMapping("/{id}")
    fun detail(@PathVariable id: Long): Transaction = service.findById(id)

    @PostMapping
    fun create(@Valid @RequestBody req: CreateTransactionRequest): ResponseEntity<Transaction> {
        val result = service.create(req)
        return ResponseEntity.status(if (result.created) HttpStatus.CREATED else HttpStatus.OK)
            .body(result.transaction)
    }

    @PutMapping("/{id}")
    fun update(
        @PathVariable id: Long,
        @Valid @RequestBody req: UpdateTransactionRequest
    ): ResponseEntity<Transaction> {
        val updated = service.update(id, req)
        return ResponseEntity.ok(updated)
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(
        @PathVariable id: Long,
        @RequestParam(required = false) bookKey: String?,
        @RequestParam(required = false) mutationId: java.util.UUID?,
        @RequestParam(required = false) expectedVersion: Long?,
    ) {
        service.delete(id, DeleteMutationRequest(bookKey, mutationId, expectedVersion))
    }
}
