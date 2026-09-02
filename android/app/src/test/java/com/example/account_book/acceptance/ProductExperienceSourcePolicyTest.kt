package com.example.account_book.acceptance

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProductExperienceSourcePolicyTest {
    @Test
    fun userVisibleProductStringsContainNoEngineeringTerms() {
        val violations = productionUiFiles().flatMap { file ->
            val relative = file.relativeTo(androidRoot()).invariantSeparatorsPath
            stringLiterals(file.readText()).flatMap { literal ->
                forbiddenUserTerms.filter(literal::contains).map { term -> "$relative: $term" }
            }
        }

        assertEquals(emptyList<String>(), violations)
    }

    @Test
    fun productEntrypointCannotReachLegacyOrUnapprovedFeatures() {
        val root = productionFile("ui/business/PersonalBookRoot.kt").readText()
        val main = productionFile("MainActivity.kt").readText()
        val source = root + main

        forbiddenRuntimeReferences.forEach { reference ->
            assertFalse("Product runtime references $reference", source.contains(reference))
        }
        assertTrue(root.contains("PersonalBookRuntime"))
        assertTrue(root.contains("ProductNavigationBar"))
    }

    @Test
    fun repositoryContainsNoHandwrittenJavaSources() {
        val repository = androidRoot().parentFile
        val javaFiles = listOf(File(androidRoot(), "app/src"), File(repository, "backend/src"))
            .filter(File::isDirectory)
            .flatMap { root -> root.walkTopDown().filter { it.isFile && it.extension == "java" }.toList() }
            .map { it.relativeTo(repository).invariantSeparatorsPath }

        assertEquals(emptyList<String>(), javaFiles)
    }

    private fun productionUiFiles(): List<File> = File(mainJavaRoot(), "com/example/account_book/ui")
        .walkTopDown()
        .filter { it.isFile && it.extension == "kt" }
        .toList()

    private fun productionFile(relativeToPackage: String): File =
        File(mainJavaRoot(), "com/example/account_book/$relativeToPackage")

    private fun mainJavaRoot(): File = File(androidRoot(), "app/src/main/java")

    private fun androidRoot(): File =
        generateSequence(File(System.getProperty("user.dir")).canonicalFile) { it.parentFile }
            .first { File(it, "app/src/main").isDirectory }

    private fun stringLiterals(source: String): List<String> = kotlinStringLiteral
        .findAll(source)
        .map { it.value }
        .toList()

    companion object {
        private val kotlinStringLiteral = Regex("\"(?:\\\\.|[^\"\\\\])*\"")
        private val forbiddenUserTerms = listOf(
            "账号与会话",
            "退出当前设备",
            "退出全部设备",
            "清除此账号的本机数据",
            "同步问题",
            "保存为待同步",
            "待同步",
            "持久失败",
            "Session",
            "Outbox",
            "本机待同步变更",
        )
        private val forbiddenRuntimeReferences = listOf(
            "AppDatabase.getDatabase",
            "account_book_db",
            "TransactionRepository.init",
            "BudgetRepository.init",
            "AiScreen",
            "SharedBook",
            "添加账本",
        )
    }
}
