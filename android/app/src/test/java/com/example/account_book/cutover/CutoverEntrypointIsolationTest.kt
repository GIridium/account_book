package com.example.account_book.cutover

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CutoverEntrypointIsolationTest {
    @Test
    fun mainActivityOnCreateOnlyRendersTheStaticMaintenanceEntry() {
        val source = sourceFile("main/java/com/example/account_book/MainActivity.kt").readText()
        val onCreate = extractFunctionBody(source, "override fun onCreate")
        val forbiddenEntries = listOf(
            "AppDatabase.getDatabase",
            "TransactionRepository.init",
            "BudgetRepository.init",
            "AccountBookApp(",
            "NavHost(",
        ).filter(onCreate::contains)

        assertTrue(
            "Legacy MainActivity runtime entries remain reachable from onCreate: $forbiddenEntries",
            forbiddenEntries.isEmpty(),
        )
        assertTrue("MainActivity does not render MaintenanceScreen", onCreate.contains("MaintenanceScreen("))

        val maintenance = sourceFile("main/java/com/example/account_book/ui/maintenance/MaintenanceScreen.kt")
        assertTrue("MaintenanceScreen source is missing", maintenance.isFile)
        val maintenanceSource = maintenance.readText()
        listOf(
            "AppDatabase",
            "TransactionRepository",
            "BudgetRepository",
            "RetrofitClient",
            "NavHost(",
            "rememberNavController(",
            "LaunchedEffect(",
            "DisposableEffect(",
            "onClick =",
        ).forEach { forbidden ->
            assertFalse("MaintenanceScreen contains a side-effect or business entry: $forbidden", maintenanceSource.contains(forbidden))
        }
    }

    private fun extractFunctionBody(source: String, signature: String): String {
        val signatureStart = source.indexOf(signature)
        assertTrue("Required function is missing: $signature", signatureStart >= 0)
        val bodyStart = source.indexOf('{', signatureStart)
        assertTrue("Required function body is missing: $signature", bodyStart >= 0)
        var depth = 0
        for (index in bodyStart until source.length) {
            when (source[index]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return source.substring(bodyStart + 1, index)
                }
            }
        }
        throw AssertionError("Required function body is unterminated: $signature")
    }

    private fun sourceFile(relativePath: String): File =
        File(androidRoot(), "app/src/$relativePath")

    private fun androidRoot(): File =
        generateSequence(File(System.getProperty("user.dir")).canonicalFile) { it.parentFile }
            .first { File(it, "app/src/main").isDirectory }
}
