package com.example.app

import com.example.app.model.CategoryEntity
import com.example.app.repository.CategoryRepository
import com.example.app.repository.UserRepository
import com.example.app.support.AuthTestData
import com.example.app.support.FakeEmailSender
import com.example.app.support.PostgresIntegrationTest
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.transaction.annotation.Transactional

@PostgresIntegrationTest
@Transactional
class CategoryApiTest {
    @Autowired lateinit var mockMvc: MockMvc
    @Autowired lateinit var fakeEmailSender: FakeEmailSender
    @Autowired lateinit var categories: CategoryRepository
    @Autowired lateinit var users: UserRepository
    private val mapper = jacksonObjectMapper()

    @BeforeEach
    fun reset() = fakeEmailSender.reset()

    @Test
    fun `category catalog requires authentication`() {
        mockMvc.get("/api/categories").andExpect {
            status { isUnauthorized() }
        }
    }

    @Test
    fun `category catalog returns only system and current user categories with stable shape and order`() {
        val current = active()
        val other = active()
        val currentCode = "user.00000000-0000-4000-8000-000000000001"
        val otherCode = "user.00000000-0000-4000-8000-000000000002"
        categories.saveAllAndFlush(
            listOf(
                CategoryEntity(
                    name = "Current user category",
                    code = currentCode,
                    type = "EXPENSE",
                    icon = "current",
                    user = users.findById(current.userId).orElseThrow(),
                ),
                CategoryEntity(
                    name = "Other user category",
                    code = otherCode,
                    type = "EXPENSE",
                    icon = "other",
                    user = users.findById(other.userId).orElseThrow(),
                ),
            )
        )

        val response = mockMvc.get("/api/categories") {
            header("Authorization", "Bearer ${current.accessToken}")
        }.andExpect {
            status { isOk() }
        }.andReturn().response

        val rows = mapper.readTree(response.contentAsString)
        assertEquals(17, rows.size())
        val codes = rows.map { it["code"].asText() }
        assertEquals(codes.sorted(), codes)
        assertTrue(currentCode in codes)
        assertFalse(otherCode in codes)
        assertTrue("expense.food" in codes)
        rows.forEach { row ->
            assertEquals(setOf("code", "name", "type", "icon"), row.fieldNames().asSequence().toSet())
            assertFalse(row.has("id"))
            assertFalse(row.has("userId"))
            assertFalse(row.has("user"))
        }
    }

    @Test
    fun `category catalog exposes no write endpoint`() {
        val current = active()
        mockMvc.post("/api/categories") {
            header("Authorization", "Bearer ${current.accessToken}")
        }.andExpect {
            status { isForbidden() }
        }
    }

    private fun active() = AuthTestData(mockMvc, fakeEmailSender).activeSession()
}
