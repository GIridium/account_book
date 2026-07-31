package com.example.account_book.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SecretLoggingPolicyTest {
    @Test
    fun retrofitHasNoBodyHeaderOrGeneralPurposeHttpLogger() {
        val retrofit = productionFile("network/RetrofitClient.kt").readText()

        assertFalse(retrofit.contains("HttpLoggingInterceptor"))
        assertFalse(retrofit.contains("Level.BODY"))
        assertFalse(retrofit.contains("Level.HEADERS"))
        assertFalse(retrofit.contains("addInterceptor(logging"))
    }

    @Test
    fun completeProductionKotlinTreeUsesOnlyTypedSafeDiagnosticLogger() {
        val files = productionKotlinFiles()
        val violations = mutableListOf<String>()

        files.forEach { file ->
            val source = file.readText()
            val relative = file.relativeTo(mainJavaRoot()).invariantSeparatorsPath
            violations += scanSource(relative, source, file.name == SAFE_LOGGER_FILE)
        }

        assertEquals(emptyList<String>(), violations)
    }

    @Test
    fun scannerRecognizesEveryProhibitedLoggingShape() {
        val samples = mapOf(
            "throwable" to "Log.e(\"tag\", \"failed\", failure)",
            "message" to "Log.e(\"tag\", \"failed ${'$'}{exception.message}\")",
            "stack" to "failure.printStackTrace()",
            "entity" to "Log.e(\"tag\", \"failed entity=${'$'}{entity.id}\")",
            "authorization" to "Log.d(\"tag\", \"Authorization=${'$'}authorization\")",
            "token" to "Log.d(\"tag\", \"Token=${'$'}token\")",
            "code" to "Log.d(\"tag\", \"验证码=${'$'}code\")",
            "key" to "Log.d(\"tag\", \"passphrase=${'$'}key\")",
            "path" to "Log.e(\"tag\", \"database path=${'$'}path\")",
            "business" to "Log.d(\"tag\", \"账目=${'$'}amount\")",
        )

        samples.forEach { (label, source) ->
            assertTrue("Scanner missed $label", scanSource("sample.kt", source, false).isNotEmpty())
        }
    }

    @Test
    fun productionApplicationDisablesSqlCipherLoggingBeforeAnyOtherInitialization() {
        val application = productionFile("AccountBookApplication.kt")
        assertTrue("Production Application is missing", application.isFile)
        val source = application.readText()
        val disableIndex = source.indexOf("Logger.setTarget(NoopTarget())")
        val superIndex = source.indexOf("super.onCreate()")
        val retrofitIndex = source.indexOf("RetrofitClient.initialize(")

        assertTrue("NoopTarget is not installed by production initialization", disableIndex >= 0)
        assertTrue("NoopTarget must precede Application initialization", disableIndex < superIndex)
        assertTrue("NoopTarget must precede network initialization", disableIndex < retrofitIndex)

        val sqlCipherInitializers = productionKotlinFiles().flatMap { file ->
            val sourceText = file.readText()
            listOf("System.loadLibrary(\"sqlcipher\")", "SupportOpenHelperFactory(")
                .filter(sourceText::contains)
                .map { file.relativeTo(mainJavaRoot()).invariantSeparatorsPath }
        }
        assertEquals(emptyList<String>(), sqlCipherInitializers)
    }

    @Test
    fun safeLoggerSourceCannotAcceptThrowableMessageOrContext() {
        val logger = productionFile("security/$SAFE_LOGGER_FILE")
        assertTrue("SafeDiagnosticLogger is missing", logger.isFile)
        val source = logger.readText()

        assertFalse(source.contains("Throwable"))
        assertFalse(source.contains("Exception"))
        assertFalse(source.contains("message:"))
        assertFalse(source.contains("entityId"))
        assertFalse(source.contains("userId"))
        assertFalse(source.contains("remoteId"))
        assertFalse(source.contains("localId"))
        assertEquals(1, UNSAFE_LOG.findAll(source).count())
        assertTrue(source.contains("Log.e(TAG, event)"))
    }

    private fun productionKotlinFiles(): List<File> = mainJavaRoot().walkTopDown()
        .filter { it.isFile && it.extension == "kt" }
        .toList()

    private fun productionFile(relativeToPackage: String): File =
        File(mainJavaRoot(), "com/example/account_book/$relativeToPackage").canonicalFile

    private fun mainJavaRoot(): File = File(androidRoot(), "app/src/main/java")

    private fun androidRoot(): File = generateSequence(File(System.getProperty("user.dir")).canonicalFile) { it.parentFile }
        .first { File(it, "app/src/main").isDirectory }

    private fun scanSource(relative: String, source: String, isSafeLogger: Boolean): List<String> = buildList {
        if (!isSafeLogger && UNSAFE_LOG.find(source) != null) add("$relative: direct android.util.Log call")
        FORBIDDEN_PATTERNS.forEach { (label, pattern) ->
            if (pattern.find(source) != null) add("$relative: $label")
        }
        SAFE_CALL.findAll(source).forEach { call ->
            if (!SAFE_CALL_SHAPE.matches(call.value)) add("$relative: dynamic SafeDiagnosticLogger call")
        }
    }

    companion object {
        private const val SAFE_LOGGER_FILE = "SafeDiagnosticLogger.kt"
        private val UNSAFE_LOG = Regex("(?:android\\.util\\.)?Log\\.(?:v|d|i|w|e|wtf)\\s*\\(")
        private val SAFE_CALL = Regex("SafeDiagnosticLogger\\.record\\([^)]*\\)")
        private val SAFE_CALL_SHAPE = Regex("SafeDiagnosticLogger\\.record\\(DiagnosticCategory\\.[A-Z0-9_]+\\)")
        private val FORBIDDEN_PATTERNS = listOf(
            "printStackTrace" to Regex("\\.printStackTrace\\s*\\("),
            "exception message interpolation" to Regex("\\$\\{\\s*(?:e|e2|exception|throwable|cause)\\.message\\s*}"),
            "stdout/stderr logging" to Regex("(?:System\\.(?:out|err)|println)\\s*(?:\\.|\\()"),
            "HTTP body/header logging" to Regex("HttpLoggingInterceptor|Level\\.(?:BODY|HEADERS)"),
            "identifier in error logging" to Regex("Log\\.e\\s*\\([^\\n]*(?:entity|user|remote|local)?[Ii]d"),
            "authentication or business secret logging" to Regex(
                "Log\\.(?:v|d|i|w|e|wtf)\\s*\\([^\\n]*(?:Authorization|Bearer|Token|验证码|passphrase|password|secret|database\\s+path|dbPath|账目|amount)",
                RegexOption.IGNORE_CASE,
            ),
        )
    }
}
