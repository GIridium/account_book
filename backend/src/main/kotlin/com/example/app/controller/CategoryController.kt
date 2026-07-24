package com.example.app.controller

import com.example.app.dto.CategoryResponse
import com.example.app.service.CategoryService
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/categories")
class CategoryController(
    private val categoryService: CategoryService,
) {
    @GetMapping
    fun getCategories(): List<CategoryResponse> = categoryService.getAccessibleCategories()
}
