package com.example.app.auth

import com.example.app.support.FakeEmailSender
import com.example.app.support.PostgresIntegrationTest
import com.example.app.support.TestAuthConfiguration
import com.example.app.support.TestAuthMailTaskDispatcher
import com.example.app.support.TestDatabaseSafetyConfig
import com.example.app.support.TestDatabaseTargetValidator
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.post
import org.springframework.transaction.annotation.Transactional
import java.net.InetSocketAddress
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.sql.DriverManager
import java.time.Duration
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.sql.DataSource

@PostgresIntegrationTest
@Transactional
class AndroidSyncEndToEndTest {
    @Autowired lateinit var mockMvc: MockMvc
    @Autowired lateinit var fakeEmailSender: FakeEmailSender
    private val mapper = jacksonObjectMapper().findAndRegisterModules()

    @BeforeEach
    fun resetMail() = fakeEmailSender.reset()

    @Test
    fun `verified Android wire identity is canonical decimal and remains stable across refresh`() {
        val suffix = UUID.randomUUID().toString().replace("-", "")
        val email = "$suffix@example.com"
        val password = "T25!${UUID.randomUUID()}"
        mockMvc.post("/api/auth/register") {
            contentType = MediaType.APPLICATION_JSON
            content = mapper.writeValueAsString(
                mapOf(
                    "username" to "task25-$suffix",
                    "email" to email,
                    "password" to password,
                ),
            )
        }.andExpect { status { isCreated() } }
        val code = fakeEmailSender.messages.single { it.email == email }.code
        val verified = mockMvc.post("/api/auth/verify-email") {
            contentType = MediaType.APPLICATION_JSON
            content = mapper.writeValueAsString(
                mapOf(
                    "email" to email,
                    "code" to code,
                    "deviceId" to "task25-${UUID.randomUUID()}",
                    "deviceName" to "Task 25 controlled device",
                ),
            )
        }.andExpect { status { isOk() } }
            .andReturn().response.contentAsString.let(mapper::readTree)

        val userId = verified["user"]["id"].asText()
        assertTrue(CANONICAL_DECIMAL.matches(userId))
        val refreshed = mockMvc.post("/api/auth/refresh") {
            contentType = MediaType.APPLICATION_JSON
            content = mapper.writeValueAsString(mapOf("refreshToken" to verified["refreshToken"].asText()))
        }.andExpect { status { isOk() } }
            .andReturn().response.contentAsString.let(mapper::readTree)

        assertEquals(userId, refreshed["user"]["id"].asText())
    }

    private companion object {
        val CANONICAL_DECIMAL = Regex("[1-9][0-9]*")
    }
}

@EnabledIfEnvironmentVariable(named = "TASK25_DEVICE_E2E", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT, properties = ["server.port=8080"])
@ActiveProfiles("test")
@Import(TestDatabaseSafetyConfig::class, TestAuthConfiguration::class)
class Task25DeviceBackendHarnessTest {
    @Autowired lateinit var fakeEmailSender: FakeEmailSender
    @Autowired lateinit var mailTaskDispatcher: TestAuthMailTaskDispatcher
    @Autowired lateinit var dataSource: DataSource

    @Test
    fun `emulator and physical device use the real isolated backend with fake mail`() {
        assertEquals(200, healthStatus())
        val migrations = dataSource.connection.use { connection ->
            connection.createStatement().use { statement ->
                statement.executeQuery(
                    "SELECT version FROM flyway_schema_history WHERE success = TRUE ORDER BY installed_rank",
                ).use { rows -> buildList { while (rows.next()) add(rows.getString(1)) } }
            }
        }
        assertEquals(listOf("1", "2", "3", "4", "5"), migrations)

        val adb = requiredEnvironment("ADB")
        val emulator = requiredEnvironment("EMULATOR_ADB_SERIAL")
        val physical = requiredEnvironment("PHYSICAL_ADB_SERIAL")
        val fixture = FakeMailCodeFixture(fakeEmailSender, mailTaskDispatcher).also(FakeMailCodeFixture::start)
        try {
            requireDevice(adb, emulator)
            requireDevice(adb, physical)
            requireAdbSuccess(adb, emulator, "reverse", "tcp:18080", "tcp:18080")
            requireAdbSuccess(adb, physical, "reverse", "tcp:8080", "tcp:8080")
            requireAdbSuccess(adb, physical, "reverse", "tcp:18080", "tcp:18080")

            fakeEmailSender.reset()
            mailTaskDispatcher.reset()
            runDeviceE2e(
                adb = adb,
                serial = emulator,
                backendOrigin = "http://10.0.2.2:8080/",
                runId = randomRunId(),
            )
            fakeEmailSender.reset()
            mailTaskDispatcher.reset()
            runDeviceE2e(
                adb = adb,
                serial = physical,
                backendOrigin = "http://127.0.0.1:8080/",
                runId = randomRunId(),
            )
            val sharedRunId = randomRunId()
            fakeEmailSender.reset()
            mailTaskDispatcher.reset()
            runSharedDeviceStep(
                adb = adb,
                serial = emulator,
                backendOrigin = "http://10.0.2.2:8080/",
                runId = sharedRunId,
                method = "sharedAccountEmulatorCreatesTheConflictBaseline",
            )
            runSharedDeviceStep(
                adb = adb,
                serial = physical,
                backendOrigin = "http://127.0.0.1:8080/",
                runId = sharedRunId,
                method = "sharedAccountPhysicalDeviceAdvancesTheServerVersion",
            )
            runSharedDeviceStep(
                adb = adb,
                serial = emulator,
                backendOrigin = "http://10.0.2.2:8080/",
                runId = sharedRunId,
                method = "sharedAccountEmulatorObserves409AndUsesTheVerifiedCurrentVersion",
            )
            assertTwoActiveDeviceSessions(sharedRunId)
            fakeEmailSender.reset()
            mailTaskDispatcher.reset()
            runPhysicalColdStartAcceptance(adb, physical, randomRunId())
            runInstrumentation(
                adb = adb,
                serial = physical,
                testName = "com.example.account_book.acceptance.ColdStartPerformanceTest#controlledBootstrapRecordsEveryApprovedSegmentWithoutMainThreadIo",
            )
        } finally {
            fixture.close()
            removeReverse(adb, emulator, 18080)
            removeReverse(adb, physical, 18080)
            removeReverse(adb, physical, 8080)
            fakeEmailSender.reset()
            mailTaskDispatcher.reset()
        }
    }

    private fun healthStatus(): Int = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(5))
        .build()
        .send(
            HttpRequest.newBuilder(URI("http://127.0.0.1:8080/api/health"))
                .timeout(Duration.ofSeconds(5))
                .GET()
                .build(),
            HttpResponse.BodyHandlers.discarding(),
        ).statusCode()

    private fun runDeviceE2e(adb: String, serial: String, backendOrigin: String, runId: String) {
        runInstrumentation(
            adb = adb,
            serial = serial,
            testName = "com.example.account_book.acceptance.EndToEndDeviceTest#realBackendRegistrationRefreshDatabaseGateAndBusinessCrud",
            arguments = mapOf(
                "task25RunId" to runId,
                "task25BackendOrigin" to backendOrigin,
                "task25FixtureOrigin" to "http://127.0.0.1:18080/",
            ),
        )
    }

    private fun runSharedDeviceStep(
        adb: String,
        serial: String,
        backendOrigin: String,
        runId: String,
        method: String,
    ) {
        runInstrumentation(
            adb = adb,
            serial = serial,
            testName = "com.example.account_book.acceptance.EndToEndDeviceTest#$method",
            arguments = mapOf(
                "task25RunId" to runId,
                "task25BackendOrigin" to backendOrigin,
                "task25FixtureOrigin" to "http://127.0.0.1:18080/",
            ),
        )
    }

    private fun assertTwoActiveDeviceSessions(runId: String) {
        dataSource.connection.use { connection ->
            connection.prepareStatement(
                """
                SELECT COUNT(*), COUNT(DISTINCT encode(session_row.device_id_hash, 'hex'))
                FROM auth_sessions session_row
                JOIN users user_row ON user_row.id = session_row.user_id
                WHERE user_row.email_normalized = ?
                  AND session_row.revoked_at IS NULL
                  AND session_row.expires_at > CURRENT_TIMESTAMP
                """.trimIndent(),
            ).use { statement ->
                statement.setString(1, "task25-$runId@example.com")
                statement.executeQuery().use { rows ->
                    check(rows.next()) { "TASK25_DEVICE_SESSION_EVIDENCE_MISSING" }
                    assertEquals(2L, rows.getLong(1))
                    assertEquals(2L, rows.getLong(2))
                }
            }
        }
    }

    private fun runPhysicalColdStartAcceptance(adb: String, physical: String, runId: String) {
        runInstrumentation(
            adb = adb,
            serial = physical,
            testName = "com.example.account_book.acceptance.ColdStartPerformanceTest#prepareRealBackendCredentialForPhysicalColdStart",
            arguments = mapOf(
                "task25RunId" to runId,
                "task25BackendOrigin" to "http://127.0.0.1:8080/",
                "task25FixtureOrigin" to "http://127.0.0.1:18080/",
            ),
        )
        try {
            requireAdbSuccess(adb, physical, "shell", "am", "force-stop", CUTOVER_PACKAGE)
            val started = adb(
                adb,
                physical,
                "shell",
                "am",
                "start",
                "-W",
                "-n",
                "$CUTOVER_PACKAGE/com.example.account_book.MainActivity",
            )
            check(started.exitCode == 0 && started.output.lineSequence().any { it.trim() == "Status: ok" }) {
                "TASK25_COLD_START_FAILED"
            }
            waitForPersonalBook(adb, physical)
            val timings = started.output.lineSequence()
                .map(String::trim)
                .filter { line ->
                    line.startsWith("ThisTime:") || line.startsWith("TotalTime:") || line.startsWith("WaitTime:")
                }
                .joinToString(" ")
            println("TASK25_PHYSICAL_COLD_START $timings personalFirstScreen=true")
        } finally {
            runInstrumentation(
                adb = adb,
                serial = physical,
                testName = "com.example.account_book.acceptance.ColdStartPerformanceTest#verifyAndCleanRealBackendPhysicalColdStart",
                arguments = mapOf("task25ColdStartVerify" to "true"),
            )
        }
    }

    private fun waitForPersonalBook(adb: String, serial: String) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30)
        while (System.nanoTime() < deadline) {
            val hierarchy = adb(adb, serial, "exec-out", "uiautomator", "dump", "/dev/tty")
            if (
                hierarchy.exitCode == 0 &&
                hierarchy.output.contains("package=\"$CUTOVER_PACKAGE\"") &&
                hierarchy.output.contains("text=\"个人账本\"")
            ) {
                return
            }
        }
        error("TASK25_PERSONAL_FIRST_SCREEN_TIMEOUT")
    }

    private fun runInstrumentation(
        adb: String,
        serial: String,
        testName: String,
        arguments: Map<String, String> = emptyMap(),
    ) {
        val command = mutableListOf(
            "shell",
            "am",
            "instrument",
            "-w",
            "-r",
            "-e",
            "class",
            testName,
        )
        arguments.forEach { (name, value) -> command += listOf("-e", name, value) }
        command += "com.example.account_book.cutover.test/androidx.test.runner.AndroidJUnitRunner"
        val result = adb(adb, serial, *command.toTypedArray())
        check(result.exitCode == 0 && result.output.contains("OK (1 test)") && !result.output.contains("FAILURES")) {
            "TASK25_DEVICE_E2E_FAILED:" + sanitizedInstrumentationFailure(result.output)
        }
    }

    private fun sanitizedInstrumentationFailure(output: String): String = output.lineSequence()
        .filter { line ->
            line.startsWith("INSTRUMENTATION_STATUS: test=") ||
                line.startsWith("INSTRUMENTATION_STATUS: stack=") ||
                line.contains("AssertionError") ||
                line.contains("EndToEndDeviceTest.kt") ||
                line.contains("ColdStartPerformanceTest.kt") ||
                line.startsWith("INSTRUMENTATION_CODE:")
        }
        .take(24)
        .joinToString("|")
        .take(4_000)

    private fun requireDevice(adb: String, serial: String) {
        val result = adb(adb, serial, "get-state")
        check(result.exitCode == 0 && result.output.trim() == "device") { "TASK25_DEVICE_NOT_READY" }
    }

    private fun requireAdbSuccess(adb: String, serial: String, vararg arguments: String) {
        check(adb(adb, serial, *arguments).exitCode == 0) { "TASK25_ADB_OPERATION_FAILED" }
    }

    private fun removeReverse(adb: String, serial: String, port: Int) {
        runCatching { adb(adb, serial, "reverse", "--remove", "tcp:$port") }
    }

    private fun adb(adb: String, serial: String, vararg arguments: String): ProcessResult {
        val process = ProcessBuilder(listOf(adb, "-s", serial) + arguments)
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader().use { it.readText() }
        check(process.waitFor(4, TimeUnit.MINUTES)) { "TASK25_ADB_TIMEOUT" }
        return ProcessResult(process.exitValue(), output)
    }

    private fun randomRunId(): String = UUID.randomUUID().toString().replace("-", "").take(20)

    private data class ProcessResult(val exitCode: Int, val output: String)

    companion object {
        private const val CUTOVER_PACKAGE = "com.example.account_book.cutover"

        @JvmStatic
        @DynamicPropertySource
        fun isolatedSchema(registry: DynamicPropertyRegistry) = Task25Schema.register(registry)

        @JvmStatic
        @AfterAll
        fun removeIsolatedSchema() = Task25Schema.dropAndVerify()
    }
}

private class FakeMailCodeFixture(
    private val mail: FakeEmailSender,
    private val tasks: TestAuthMailTaskDispatcher,
) : AutoCloseable {
    private val executor = Executors.newSingleThreadExecutor()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 18080), 0).apply {
        createContext("/verification/") { exchange -> respond(exchange, FakeEmailSender.Type.VERIFICATION) }
        createContext("/reset/") { exchange -> respond(exchange, FakeEmailSender.Type.PASSWORD_RESET) }
        this.executor = this@FakeMailCodeFixture.executor
    }

    fun start() = server.start()

    private fun respond(exchange: HttpExchange, type: FakeEmailSender.Type) {
        val runId = exchange.requestURI.path.substringAfterLast('/')
        val expectedEmail = "task25-$runId@example.com"
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15)
        var code: String? = null
        while (System.nanoTime() < deadline && code == null) {
            tasks.runAll()
            code = mail.messages.lastOrNull { it.email == expectedEmail && it.type == type }?.code
            if (code == null) Thread.onSpinWait()
        }
        val valid = exchange.requestMethod == "GET" && RUN_ID.matches(runId) && CODE.matches(code.orEmpty())
        val bytes = if (valid) code!!.toByteArray(Charsets.US_ASCII) else ByteArray(0)
        exchange.responseHeaders.add("Content-Type", "text/plain; charset=us-ascii")
        exchange.sendResponseHeaders(if (valid) 200 else 404, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
    }

    override fun close() {
        server.stop(0)
        executor.shutdownNow()
    }

    private companion object {
        val RUN_ID = Regex("[0-9a-f]{20}")
        val CODE = Regex("[0-9]{6}")
    }
}

private object Task25Schema {
    private val schema = "task25_" + UUID.randomUUID().toString().replace("-", "")
    private val schemaPattern = Regex("task25_[0-9a-f]{32}")
    private lateinit var url: String
    private lateinit var username: String
    private lateinit var password: String

    fun register(registry: DynamicPropertyRegistry) {
        check(schemaPattern.matches(schema))
        url = requiredEnvironment("TEST_DB_URL")
        username = requiredEnvironment("TEST_DB_USERNAME")
        password = requiredEnvironment("TEST_DB_PASSWORD")
        TestDatabaseTargetValidator.validate(url, username)
        DriverManager.getConnection(url, username, password).use { connection ->
            connection.createStatement().use { statement ->
                statement.executeQuery("SELECT current_database(), current_user").use { rows ->
                    check(rows.next() && rows.getString(1) == "account_book_test" && rows.getString(2) == "account_book_test") {
                        "UNSAFE_TASK25_DATABASE_TARGET"
                    }
                }
                statement.execute("CREATE SCHEMA \"$schema\"")
            }
        }
        val scopedUrl = url + if (url.contains('?')) "&currentSchema=$schema" else "?currentSchema=$schema"
        registry.add("spring.datasource.url") { scopedUrl }
        registry.add("spring.flyway.schemas") { schema }
        registry.add("spring.flyway.default-schema") { schema }
        registry.add("spring.jpa.properties.hibernate.default_schema") { schema }
    }

    fun dropAndVerify() {
        check(schemaPattern.matches(schema))
        if (!::url.isInitialized) return
        DriverManager.getConnection(url, username, password).use { connection ->
            connection.createStatement().use { statement ->
                statement.execute("DROP SCHEMA \"$schema\" CASCADE")
                statement.executeQuery("SELECT COUNT(*) FROM pg_namespace WHERE nspname = '$schema'").use { rows ->
                    check(rows.next() && rows.getLong(1) == 0L) { "TASK25_SCHEMA_CLEANUP_FAILED" }
                }
            }
        }
        password = ""
    }
}

private fun requiredEnvironment(name: String): String =
    System.getenv(name)?.takeIf(String::isNotBlank) ?: error("MISSING_TASK25_ENVIRONMENT")
