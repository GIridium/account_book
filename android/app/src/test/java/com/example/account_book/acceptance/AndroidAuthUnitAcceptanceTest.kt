package com.example.account_book.acceptance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AndroidAuthUnitAcceptanceTest {
    @Test
    fun task24EvidenceMapsEveryTestMatrixEntryExactlyOnce() {
        val evidence = repoFile("docs/android-auth/evidence/task-24-android-layered-acceptance.md")
        assertTrue("Task 24 evidence is missing", evidence.isFile)

        val mapped = TM_ROW.findAll(evidence.readText())
            .map { it.groupValues[1].toInt() }
            .toList()

        assertEquals((1..70).toList(), mapped)
        assertEquals(70, mapped.distinct().size)
    }

    @Test
    fun task25BoundaryAndAcceptanceAssetsStayExplicit() {
        val evidence = repoFile("docs/android-auth/evidence/task-24-android-layered-acceptance.md").readText()
        assertTrue(evidence.contains(TASK_25_TODO))
        assertTrue(evidence.contains("Task 25"))

        REQUIRED_ASSETS.forEach { relative ->
            assertTrue("Missing Task 24 asset: $relative", repoFile(relative).isFile)
        }
    }

    private fun repoFile(relative: String): File = File(repositoryRoot(), relative).canonicalFile

    private fun repositoryRoot(): File = generateSequence(File(requireNotNull(System.getProperty("user.dir"))).canonicalFile) {
        it.parentFile
    }.first { File(it, "android/app/src").isDirectory && File(it, "docs/android-auth").isDirectory }

    private companion object {
        val TM_ROW = Regex("(?m)^\\| TM-(\\d{3}) \\|")
        const val TASK_25_TODO = "验证Budget DELETE响应丢失后的最终收敛，不允许Outbox永久滞留。"
        val REQUIRED_ASSETS = listOf(
            "android/app/src/test/java/com/example/account_book/acceptance/AndroidAuthUnitAcceptanceTest.kt",
            "android/app/src/test/java/com/example/account_book/acceptance/SecretLeakRegressionTest.kt",
            "android/app/src/androidTest/java/com/example/account_book/acceptance/AndroidAuthInstrumentedAcceptanceTest.kt",
            "android/app/src/androidTest/java/com/example/account_book/acceptance/DualAccountIsolationTest.kt",
            "android/app/src/androidTest/java/com/example/account_book/acceptance/ColdStartAndNetworkRecoveryTest.kt",
            "android/scripts/check-sensitive-output.ps1",
        )
    }
}
