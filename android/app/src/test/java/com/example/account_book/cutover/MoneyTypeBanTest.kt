package com.example.account_book.cutover

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class MoneyTypeBanTest {
    @Test fun authoritativeBusinessSourcesContainNoFloatOrDoubleMoney() {
        val root = File(androidRoot(), "app/src/main/java/com/example/account_book")
        val violations = root.walkTopDown().filter { it.isFile && it.extension == "kt" }
            .filter { it.invariantSeparatorsPath.contains("/domain/") || it.invariantSeparatorsPath.contains("/data/user/") || it.invariantSeparatorsPath.contains("/sync/") }
            .filter { Regex("\\b(Float|Double)\\b|toFloat|toDouble").containsMatchIn(it.readText()) }
            .map { it.relativeTo(root).invariantSeparatorsPath }.toList()
        assertEquals(emptyList<String>(), violations)
    }

    private fun androidRoot(): File = generateSequence(File(System.getProperty("user.dir")).canonicalFile) { it.parentFile }
        .first { File(it, "app/src/main").isDirectory }
}
