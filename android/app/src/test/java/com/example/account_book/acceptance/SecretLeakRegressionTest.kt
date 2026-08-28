package com.example.account_book.acceptance

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SecretLeakRegressionTest {
    @Test
    fun scannerHasControlledFixtureAndRedactedFindingContract() {
        val script = repoFile("android/scripts/check-sensitive-output.ps1")
        assertTrue(script.isFile)
        val source = script.readText()

        assertTrue(source.contains("CreateFixture"))
        assertTrue(source.contains("RemoveFixture"))
        assertTrue(source.contains("TASK24_CONTROLLED_SECRET"))
        assertTrue(source.contains("category="))
        assertTrue(source.contains("rule="))
        assertTrue(source.contains("location="))
        assertFalse(source.contains("Get-Content .env"))
        assertFalse(source.contains("Write-Output $" + "match.Value"))
    }

    @Test
    fun scannerCoversSourcesReportsAndTargetProcessLogcatWithoutBroadCaches() {
        val source = repoFile("android/scripts/check-sensitive-output.ps1").readText()

        assertTrue(source.contains("app/src"))
        assertTrue(source.contains("test-results"))
        assertTrue(source.contains("androidTests"))
        assertTrue(source.contains("LogcatPath"))
        assertTrue(source.contains("token-or-credential"))
        assertTrue(source.contains("database-path"))
        assertTrue(source.contains("raw-auth-response"))
        assertFalse(source.contains(".gradle"))
    }

    private fun repoFile(relative: String): File = File(repositoryRoot(), relative).canonicalFile

    private fun repositoryRoot(): File = generateSequence(File(requireNotNull(System.getProperty("user.dir"))).canonicalFile) {
        it.parentFile
    }.first { File(it, "android/app/src").isDirectory }
}
