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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.Future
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

    @Test
    fun `BUG 10 same account converges Transaction and Budget across the two approved devices`() {
        assertEquals(200, healthStatus())
        val adb = requiredEnvironment("ADB")
        val emulator = requiredEnvironment("EMULATOR_ADB_SERIAL")
        val physical = requiredEnvironment("PHYSICAL_ADB_SERIAL")
        val runId = randomRunId()
        val fixture = FakeMailCodeFixture(fakeEmailSender, mailTaskDispatcher).also(FakeMailCodeFixture::start)
        var deviceA: RunningInstrumentation? = null
        try {
            requireDevice(adb, emulator)
            requireDevice(adb, physical)
            requireAdbSuccess(adb, emulator, "reverse", "tcp:18080", "tcp:18080")
            requireAdbSuccess(adb, physical, "reverse", "tcp:8080", "tcp:8080")
            requireAdbSuccess(adb, physical, "reverse", "tcp:18080", "tcp:18080")
            fakeEmailSender.reset()
            mailTaskDispatcher.reset()

            val startedDeviceA = startInstrumentation(
                adb = adb,
                serial = emulator,
                testName = "com.example.account_book.acceptance.Bug10RealBackendDeviceTest#deviceAKeepsTheOpenUiAndPullsDeviceBTransactionAndBudget",
                arguments = bug10Arguments(runId, "http://10.0.2.2:8080/"),
            )
            deviceA = startedDeviceA
            awaitDeviceAReady(fixture, runId, startedDeviceA, adb, emulator)
            runInstrumentation(
                adb = adb,
                serial = physical,
                testName = "com.example.account_book.acceptance.Bug10RealBackendDeviceTest#deviceBUploadsTransactionAndBudgetThroughRepositoryOutboxAndLocalWriteSync",
                arguments = bug10Arguments(runId, "http://127.0.0.1:8080/"),
            )
            runInstrumentation(
                adb = adb,
                serial = physical,
                testName = "com.example.account_book.acceptance.Bug10RealBackendDeviceTest#deviceBWithFreshLocalDatabasePullsBothEntitiesOnAuthentication",
                arguments = bug10Arguments(runId, "http://127.0.0.1:8080/"),
            )
            val deviceAResult = awaitInstrumentation(startedDeviceA)
            requireInstrumentationSuccess(deviceAResult)

            val facts = bug10ServerFacts(runId)
            assertEquals(1L, facts.transactions)
            assertEquals(1L, facts.budgets)
            assertTwoActiveDeviceSessions(runId)
            println(
                "BUG10_REAL_BACKEND serverTransactions=${facts.transactions} serverBudgets=${facts.budgets} " +
                    "deviceA=$emulator deviceB=$physical activeDeviceSessions=2 fakeSmtp=true",
            )
        } finally {
            deviceA?.close()
            fixture.close()
            removeReverse(adb, emulator, 18080)
            removeReverse(adb, physical, 18080)
            removeReverse(adb, physical, 8080)
            fakeEmailSender.reset()
            mailTaskDispatcher.reset()
        }
    }

    @Test
    fun `sync queue fixes pass one retained real App two device chain`() {
        assertEquals(200, healthStatus())
        val adb = requiredEnvironment("ADB")
        val emulator = requiredEnvironment("EMULATOR_ADB_SERIAL")
        val physical = requiredEnvironment("PHYSICAL_ADB_SERIAL")
        val emulatorUser = requiredEnvironment("SYNC_E2E_EMULATOR_USER").also(::requireAndroidUserId)
        val physicalUser = requiredEnvironment("SYNC_E2E_PHYSICAL_USER").also(::requireAndroidUserId)
        val resumedRunId = System.getenv("SYNC_E2E_RESUME_RUN_ID")?.takeIf(String::isNotBlank)
        resumedRunId?.let {
            check(SYNC_RUN_ID.matches(it)) { "SYNC_E2E_RESUME_RUN_ID_INVALID" }
        }
        val runId = resumedRunId ?: randomRunId()
        val resumeFromOnlineEdit = resumedRunId != null
        val fixture = FakeMailCodeFixture(fakeEmailSender, mailTaskDispatcher).also(FakeMailCodeFixture::start)
        var deviceA: RunningInstrumentation? = null
        var deviceB: RunningInstrumentation? = null
        var airplaneModeEnabled = false
        try {
            requireDevice(adb, emulator)
            requireDevice(adb, physical)
            requirePackageForUser(adb, emulator, emulatorUser, CUTOVER_PACKAGE)
            requirePackageForUser(adb, emulator, emulatorUser, "$CUTOVER_PACKAGE.test")
            requirePackageForUser(adb, physical, physicalUser, CUTOVER_PACKAGE)
            requirePackageForUser(adb, physical, physicalUser, "$CUTOVER_PACKAGE.test")
            requireAdbSuccess(adb, emulator, "shell", "input", "keyevent", "KEYCODE_WAKEUP")
            requireAdbSuccess(adb, emulator, "shell", "wm", "dismiss-keyguard")
            requireAdbSuccess(adb, physical, "shell", "input", "keyevent", "KEYCODE_WAKEUP")
            requireAdbSuccess(adb, physical, "shell", "wm", "dismiss-keyguard")
            check(adb(adb, emulator, "shell", "cmd", "connectivity", "airplane-mode").output.trim() == "disabled") {
                "SYNC_E2E_REQUIRES_EMULATOR_NETWORK_ON"
            }
            requireAdbSuccess(adb, emulator, "reverse", "tcp:18080", "tcp:18080")
            requireAdbSuccess(adb, physical, "reverse", "tcp:8080", "tcp:8080")
            requireAdbSuccess(adb, physical, "reverse", "tcp:18080", "tcp:18080")
            requireAdbSuccess(adb, emulator, "logcat", "-c")
            fakeEmailSender.reset()
            mailTaskDispatcher.reset()

            if (resumeFromOnlineEdit) {
                assertEquals(
                    SyncTransactionFacts(1, 2, "sync-$runId-online", "2.00"),
                    syncFacts(runId),
                )
            }

            val arguments = mapOf(
                "syncRunId" to runId,
                "syncFixtureOrigin" to "http://127.0.0.1:18080/",
            )
            val runningDeviceA = startInstrumentation(
                adb = adb,
                serial = emulator,
                userId = emulatorUser,
                testName = "com.example.account_book.acceptance.RealAppDualDeviceSyncAcceptanceTest#" +
                    if (resumeFromOnlineEdit) {
                        "deviceAResumesTheRealAppFromConfirmedOnlineEdit"
                    } else {
                        "deviceAUsesTheRealAppForCreateEditOfflineRecoveryAndDelete"
                    },
                arguments = arguments,
            )
            deviceA = runningDeviceA
            requireAdbSuccess(adb, emulator, "shell", "input", "keyevent", "KEYCODE_WAKEUP")
            requireAdbSuccess(adb, emulator, "shell", "wm", "dismiss-keyguard")
            val runningDeviceB = startInstrumentation(
                adb = adb,
                serial = physical,
                userId = physicalUser,
                testName = "com.example.account_book.acceptance.RealAppDualDeviceSyncAcceptanceTest#" +
                    if (resumeFromOnlineEdit) {
                        "deviceBResumesTheRealAppFromConfirmedOnlineEdit"
                    } else {
                        "deviceBUsesTheRealAppLoginAndForegroundSyncForEveryRemoteChange"
                    },
                arguments = arguments,
            )
            deviceB = runningDeviceB
            requireAdbSuccess(adb, physical, "shell", "input", "keyevent", "KEYCODE_WAKEUP")
            requireAdbSuccess(adb, physical, "shell", "wm", "dismiss-keyguard")

            if (resumeFromOnlineEdit) {
                println("SYNC_E2E_STEP resumed serverCount=1 version=2")
            } else {
                awaitSyncSignal(fixture, runId, "a-created-local", runningDeviceA, runningDeviceB)
                assertEquals(
                    SyncTransactionFacts(1, 1, "sync-$runId-created", "1.00"),
                    awaitSyncFacts(runId, SyncTransactionFacts(1, 1, "sync-$runId-created", "1.00")),
                )
                fixture.signalSync(runId, "host-created-confirmed")
                println("SYNC_E2E_STEP create serverCount=1 version=1 deviceBVisible=pending")

                awaitSyncSignal(fixture, runId, "a-online-local", runningDeviceA, runningDeviceB)
                assertEquals(
                    SyncTransactionFacts(1, 2, "sync-$runId-online", "2.00"),
                    awaitSyncFacts(runId, SyncTransactionFacts(1, 2, "sync-$runId-online", "2.00")),
                )
                fixture.signalSync(runId, "host-online-confirmed")
                println("SYNC_E2E_STEP edit serverCount=1 version=2")
            }

            awaitSyncSignal(fixture, runId, "a-ready-offline", runningDeviceA, runningDeviceB)
            requireAdbSuccess(adb, emulator, "shell", "cmd", "connectivity", "airplane-mode", "enable")
            airplaneModeEnabled = true
            awaitOfflineLocalSave(adb, emulator, runId, runningDeviceA, runningDeviceB)
            assertEquals(
                SyncTransactionFacts(1, 2, "sync-$runId-online", "2.00"),
                syncFacts(runId),
            )
            println("SYNC_E2E_STEP offlineLocalSaved serverUnchanged=true version=2")
            requireAdbSuccess(adb, emulator, "shell", "cmd", "connectivity", "airplane-mode", "disable")
            airplaneModeEnabled = false

            awaitSyncSignal(fixture, runId, "a-offline-online", runningDeviceA, runningDeviceB)
            assertEquals(
                SyncTransactionFacts(1, 3, "sync-$runId-offline", "3.00"),
                awaitSyncFacts(runId, SyncTransactionFacts(1, 3, "sync-$runId-offline", "3.00")),
            )
            fixture.signalSync(runId, "host-offline-confirmed")
            println("SYNC_E2E_STEP offlineRecovered serverCount=1 version=3")

            awaitSyncSignal(fixture, runId, "a-delete-local", runningDeviceA, runningDeviceB)
            assertEquals(SyncTransactionFacts.EMPTY, awaitSyncFacts(runId, SyncTransactionFacts.EMPTY))
            fixture.signalSync(runId, "host-delete-confirmed")
            println("SYNC_E2E_STEP delete serverCount=0")

            awaitSyncSignal(fixture, runId, "a-final", runningDeviceA, runningDeviceB)
            awaitSyncSignal(fixture, runId, "b-final", runningDeviceA, runningDeviceB)
            requireInstrumentationSuccess(awaitInstrumentation(runningDeviceA))
            requireInstrumentationSuccess(awaitInstrumentation(runningDeviceB))
            assertEquals(SyncTransactionFacts.EMPTY, syncFacts(runId))
            assertTwoActiveDeviceSessions(runId)
            println(
                "SYNC_E2E_RESULT passed=true deviceA=$emulator userA=$emulatorUser " +
                    "deviceB=$physical userB=$physicalUser serverCount=0 activeDeviceSessions=2 " +
                    "realMainActivity=true realConnectivityObserver=true fakeSmtp=true",
            )
        } finally {
            if (airplaneModeEnabled) {
                runCatching {
                    requireAdbSuccess(adb, emulator, "shell", "cmd", "connectivity", "airplane-mode", "disable")
                }
            }
            deviceA?.close()
            deviceB?.close()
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

    private fun requireAndroidUserId(userId: String) {
        check(ANDROID_USER_ID.matches(userId) && userId.toInt() > 0) { "SYNC_E2E_ANDROID_USER_INVALID" }
    }

    private fun requirePackageForUser(adb: String, serial: String, userId: String, packageName: String) {
        val result = adb(adb, serial, "shell", "pm", "path", "--user", userId, packageName)
        check(result.exitCode == 0 && result.output.lineSequence().any { it.startsWith("package:") }) {
            "SYNC_E2E_PACKAGE_NOT_INSTALLED_FOR_USER"
        }
    }

    private fun awaitSyncSignal(
        fixture: FakeMailCodeFixture,
        runId: String,
        action: String,
        deviceA: RunningInstrumentation,
        deviceB: RunningInstrumentation,
    ) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(120)
        while (System.nanoTime() < deadline) {
            if (fixture.awaitSync(runId, action, 250, TimeUnit.MILLISECONDS)) return
            check(deviceA.isAlive() && deviceB.isAlive()) {
                "SYNC_E2E_DEVICE_EXITED action=$action deviceA=${deviceA.hostState()} " +
                    "deviceB=${deviceB.hostState()} safeA=${deviceA.safeOutput()} safeB=${deviceB.safeOutput()}"
            }
        }
        error(
            "SYNC_E2E_SIGNAL_TIMEOUT action=$action deviceA=${deviceA.hostState()} " +
                "deviceB=${deviceB.hostState()} safeA=${deviceA.safeOutput()} safeB=${deviceB.safeOutput()}",
        )
    }

    private fun awaitOfflineLocalSave(
        adb: String,
        emulator: String,
        runId: String,
        deviceA: RunningInstrumentation,
        deviceB: RunningInstrumentation,
    ) {
        val marker = "OFFLINE_LOCAL_SAVED runId=$runId"
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60)
        while (System.nanoTime() < deadline) {
            val logcat = adb(adb, emulator, "logcat", "-d", "-s", "AccountBookSyncE2E:I", "*:S")
            if (logcat.exitCode == 0 && logcat.output.contains(marker)) return
            check(deviceA.isAlive() && deviceB.isAlive()) {
                "SYNC_E2E_DEVICE_EXITED action=offline-local-save deviceA=${deviceA.hostState()} " +
                    "deviceB=${deviceB.hostState()} safeA=${deviceA.safeOutput()} safeB=${deviceB.safeOutput()}"
            }
            Thread.sleep(100)
        }
        error("SYNC_E2E_OFFLINE_LOCAL_SAVE_TIMEOUT")
    }

    private fun awaitSyncFacts(runId: String, expected: SyncTransactionFacts): SyncTransactionFacts {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(45)
        var actual = syncFacts(runId)
        while (actual != expected && System.nanoTime() < deadline) {
            Thread.sleep(100)
            actual = syncFacts(runId)
        }
        return actual
    }

    private fun syncFacts(runId: String): SyncTransactionFacts = dataSource.connection.use { connection ->
        connection.prepareStatement(
            """
            SELECT COUNT(*), COALESCE(MAX(bill.version), 0), COALESCE(MAX(bill.remark), ''),
                   COALESCE(MAX(bill.amount), 0)
            FROM bills bill
            JOIN users user_row ON user_row.id = bill.user_id
            WHERE user_row.email_normalized = ?
            """.trimIndent(),
        ).use { statement ->
            statement.setString(1, "task25-$runId@example.com")
            statement.executeQuery().use { rows ->
                check(rows.next()) { "SYNC_E2E_SERVER_FACTS_MISSING" }
                val count = rows.getLong(1)
                if (count == 0L) {
                    SyncTransactionFacts.EMPTY
                } else {
                    SyncTransactionFacts(
                        count = count,
                        version = rows.getLong(2),
                        remark = rows.getString(3),
                        amount = rows.getBigDecimal(4).setScale(2).toPlainString(),
                    )
                }
            }
        }
    }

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
                hierarchy.output.contains("text=\"首页\"")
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
        userId: String? = null,
    ) {
        val result = adb(adb, serial, *instrumentationCommand(testName, arguments, userId).toTypedArray())
        requireInstrumentationSuccess(ProcessResult.fromRaw(result.exitCode, result.output))
    }

    private fun startInstrumentation(
        adb: String,
        serial: String,
        testName: String,
        arguments: Map<String, String>,
        userId: String? = null,
    ): RunningInstrumentation = RunningInstrumentation(
        ProcessBuilder(listOf(adb, "-s", serial) + instrumentationCommand(testName, arguments, userId))
        .redirectErrorStream(true)
        .start(),
    )

    private fun instrumentationCommand(
        testName: String,
        arguments: Map<String, String>,
        userId: String? = null,
    ): List<String> {
        val command = mutableListOf(
            "shell",
            "am",
            "instrument",
        )
        if (userId != null) command += listOf("--user", userId)
        command += listOf("-w", "-r", "-e", "class", testName)
        arguments.forEach { (name, value) -> command += listOf("-e", name, value) }
        command += "com.example.account_book.cutover.test/androidx.test.runner.AndroidJUnitRunner"
        return command
    }

    private fun awaitDeviceAReady(
        fixture: FakeMailCodeFixture,
        runId: String,
        deviceA: RunningInstrumentation,
        adb: String,
        emulator: String,
    ) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60)
        while (true) {
            val remainingNanos = deadline - System.nanoTime()
            if (remainingNanos <= 0) {
                error(
                    "BUG10_DEVICE_A_NOT_READY host=${deviceA.hostState()} " +
                        "deviceInstrumentation=${deviceInstrumentationState(adb, emulator)} " +
                        "safeOutput=${deviceA.safeOutput()}",
                )
            }
            if (fixture.awaitBug10DeviceA(runId, minOf(remainingNanos, TimeUnit.MILLISECONDS.toNanos(250)), TimeUnit.NANOSECONDS)) {
                return
            }
            if (!deviceA.isAlive()) {
                val result = deviceA.completedResult()
                error(
                    "BUG10_DEVICE_A_EXITED exitCode=${result.exitCode} " +
                        "deviceInstrumentation=${deviceInstrumentationState(adb, emulator)} " +
                        "safeOutput=${result.safeOutput}",
                )
            }
        }
    }

    private fun awaitInstrumentation(process: RunningInstrumentation): ProcessResult {
        check(process.waitFor(3, TimeUnit.MINUTES)) { "BUG10_DEVICE_A_TIMEOUT host=${process.hostState()} safeOutput=${process.safeOutput()}" }
        return process.completedResult()
    }

    private fun requireInstrumentationSuccess(result: ProcessResult) {
        check(result.exitCode == 0 && result.instrumentationOk && !result.instrumentationFailures) {
            "TASK25_DEVICE_E2E_FAILED:safeOutput=${result.safeOutput}"
        }
    }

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

    private fun deviceInstrumentationState(adb: String, serial: String): String = runCatching {
        val process = ProcessBuilder(adb, "-s", serial, "shell", "pidof", "$CUTOVER_PACKAGE.test")
            .redirectErrorStream(true)
            .start()
        if (!process.waitFor(5, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            return@runCatching "unknown-timeout"
        }
        val output = process.inputStream.bufferedReader().use { it.readText() }
        if (process.exitValue() == 0 && output.trim().isNotEmpty()) "present" else "not-observed"
    }.getOrElse { "unknown" }

    private fun adb(adb: String, serial: String, vararg arguments: String): AdbResult {
        val process = ProcessBuilder(listOf(adb, "-s", serial) + arguments)
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader().use { it.readText() }
        check(process.waitFor(4, TimeUnit.MINUTES)) { "TASK25_ADB_TIMEOUT" }
        return AdbResult(process.exitValue(), output)
    }

    private fun randomRunId(): String = UUID.randomUUID().toString().replace("-", "").take(20)

    private fun bug10Arguments(runId: String, backendOrigin: String) = mapOf(
        "task25RunId" to runId,
        "task25BackendOrigin" to backendOrigin,
        "task25FixtureOrigin" to "http://127.0.0.1:18080/",
    )

    private fun bug10ServerFacts(runId: String): Bug10ServerFacts = dataSource.connection.use { connection ->
        connection.prepareStatement(
            """
            SELECT
                (SELECT COUNT(*) FROM bills bill JOIN users user_row ON user_row.id = bill.user_id
                 WHERE user_row.email_normalized = ? AND bill.remark = ? AND bill.amount = 123.45),
                (SELECT COUNT(*) FROM budgets budget JOIN users user_row ON user_row.id = budget.user_id
                 WHERE user_row.email_normalized = ? AND budget.category_code = 'expense.food'
                   AND budget.limit_amount = 543.21)
            """.trimIndent(),
        ).use { statement ->
            val email = "task25-$runId@example.com"
            statement.setString(1, email)
            statement.setString(2, "bug10-$runId")
            statement.setString(3, email)
            statement.executeQuery().use { rows ->
                check(rows.next()) { "BUG10_SERVER_FACTS_MISSING" }
                Bug10ServerFacts(rows.getLong(1), rows.getLong(2))
            }
        }
    }

    private data class AdbResult(val exitCode: Int, val output: String)

    private data class ProcessResult(
        val exitCode: Int,
        val safeOutput: String,
        val instrumentationOk: Boolean,
        val instrumentationFailures: Boolean,
    ) {
        companion object {
            fun fromRaw(exitCode: Int, output: String): ProcessResult {
                val safe = SafeInstrumentationOutput().also { collector ->
                    output.lineSequence().forEach(collector::append)
                }
                return ProcessResult(
                    exitCode = exitCode,
                    safeOutput = safe.snapshot(),
                    instrumentationOk = safe.instrumentationOk(),
                    instrumentationFailures = safe.instrumentationFailures(),
                )
            }
        }
    }
    private data class Bug10ServerFacts(val transactions: Long, val budgets: Long)
    private data class SyncTransactionFacts(
        val count: Long,
        val version: Long,
        val remark: String,
        val amount: String,
    ) {
        companion object {
            val EMPTY = SyncTransactionFacts(0, 0, "", "")
        }
    }

    private class RunningInstrumentation(
        private val process: Process,
    ) : AutoCloseable {
        private val safeOutput = SafeInstrumentationOutput()
        private val readerExecutor = Executors.newSingleThreadExecutor()
        private val reader: Future<*> = readerExecutor.submit {
            runCatching {
                process.inputStream.bufferedReader().useLines { lines -> lines.forEach(safeOutput::append) }
            }.onFailure { safeOutput.markReaderFailure(it) }
        }

        fun isAlive(): Boolean = process.isAlive

        fun waitFor(timeout: Long, unit: TimeUnit): Boolean = process.waitFor(timeout, unit)

        fun completedResult(): ProcessResult {
            check(!process.isAlive) { "BUG10_DEVICE_A_RESULT_REQUESTED_WHILE_RUNNING" }
            awaitReader()
            return ProcessResult(
                exitCode = process.exitValue(),
                safeOutput = safeOutput.snapshot(),
                instrumentationOk = safeOutput.instrumentationOk(),
                instrumentationFailures = safeOutput.instrumentationFailures(),
            )
        }

        fun hostState(): String = if (process.isAlive) "running" else "exited:${process.exitValue()}"

        fun safeOutput(): String = safeOutput.snapshot()

        override fun close() {
            if (process.isAlive) {
                process.destroy()
                if (!process.waitFor(5, TimeUnit.SECONDS)) {
                    process.destroyForcibly()
                    process.waitFor(5, TimeUnit.SECONDS)
                }
            }
            runCatching { process.inputStream.close() }
            awaitReader()
            readerExecutor.shutdownNow()
        }

        private fun awaitReader() {
            runCatching { reader.get(10, TimeUnit.SECONDS) }
                .onFailure { safeOutput.markReaderFailure(it) }
        }
    }

    private class SafeInstrumentationOutput {
        private val entries = ArrayDeque<String>()
        private var sawOk = false
        private var sawFailures = false

        @Synchronized
        fun append(line: String) {
            if (line == "OK (1 test)") sawOk = true
            if (line.contains("FAILURES")) sawFailures = true
            safeEntry(line)?.let { entry ->
                if (entries.size == MAX_ENTRIES) entries.removeFirst()
                if (entries.lastOrNull() != entry) entries.addLast(entry)
            }
        }

        @Synchronized
        fun markReaderFailure(error: Throwable) {
            val entry = "output-reader-${error::class.simpleName ?: "failure"}"
            if (entries.size == MAX_ENTRIES) entries.removeFirst()
            if (entries.lastOrNull() != entry) entries.addLast(entry)
        }

        @Synchronized
        fun snapshot(): String = entries.joinToString(",").ifBlank { "none" }.take(MAX_CHARACTERS)

        @Synchronized
        fun instrumentationOk(): Boolean = sawOk

        @Synchronized
        fun instrumentationFailures(): Boolean = sawFailures

        private fun safeEntry(line: String): String? {
            TEST_STATUS.matchEntire(line)?.let { return "test=${it.groupValues[1]}" }
            CLASS_STATUS.matchEntire(line)?.let { return "class=${it.groupValues[1]}" }
            CODE_STATUS.matchEntire(line)?.let { return "instrumentationCode=${it.groupValues[1]}" }
            if (line == "OK (1 test)") return "instrumentation-ok"
            if (line.contains("FAILURES")) return "instrumentation-failures"
            ERROR_TYPE.find(line)?.let { return "exception=${it.value.substringAfterLast('.')}" }
            SOURCE_LOCATION.find(line)?.let { return "source=${it.value}" }
            return null
        }

        private companion object {
            const val MAX_ENTRIES = 48
            const val MAX_CHARACTERS = 4_000
            val TEST_STATUS = Regex("INSTRUMENTATION_STATUS: test=([A-Za-z0-9_.#-]+)")
            val CLASS_STATUS = Regex("INSTRUMENTATION_STATUS: class=([A-Za-z0-9_.]+)")
            val CODE_STATUS = Regex("INSTRUMENTATION_CODE: (-?[0-9]+)")
            val ERROR_TYPE = Regex("(?:[A-Za-z_][A-Za-z0-9_$.]*)(?:Exception|Error)")
            val SOURCE_LOCATION = Regex("[A-Za-z0-9_$.]+\\.kt:[0-9]+")
        }
    }

    companion object {
        private const val CUTOVER_PACKAGE = "com.example.account_book.cutover"
        private val ANDROID_USER_ID = Regex("[0-9]{1,6}")
        private val SYNC_RUN_ID = Regex("[0-9a-f]{20}")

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
    private val executor = Executors.newFixedThreadPool(4)
    private val bug10Coordinations = ConcurrentHashMap<String, Bug10Coordination>()
    private val syncCoordinations = ConcurrentHashMap<String, ConcurrentHashMap<String, CountDownLatch>>()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 18080), 0).apply {
        createContext("/verification/") { exchange -> respond(exchange, FakeEmailSender.Type.VERIFICATION) }
        createContext("/reset/") { exchange -> respond(exchange, FakeEmailSender.Type.PASSWORD_RESET) }
        createContext("/bug10/") { exchange -> coordinateBug10(exchange) }
        createContext("/sync/") { exchange -> coordinateSync(exchange) }
        this.executor = this@FakeMailCodeFixture.executor
    }

    fun start() = server.start()

    fun awaitBug10DeviceA(runId: String, timeout: Long, unit: TimeUnit): Boolean {
        check(RUN_ID.matches(runId))
        return bug10Coordinations.computeIfAbsent(runId) { Bug10Coordination() }.deviceAReady.await(timeout, unit)
    }

    fun awaitSync(runId: String, action: String, timeout: Long, unit: TimeUnit): Boolean =
        syncLatch(runId, action).await(timeout, unit)

    fun signalSync(runId: String, action: String) {
        syncLatch(runId, action).countDown()
    }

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

    private fun coordinateBug10(exchange: HttpExchange) {
        val parts = exchange.requestURI.path.trim('/').split('/')
        val validPath = parts.size == 3 && parts[0] == "bug10" && RUN_ID.matches(parts[2])
        val coordination = parts.getOrNull(2)?.takeIf(RUN_ID::matches)?.let {
            bug10Coordinations.computeIfAbsent(it) { Bug10Coordination() }
        }
        val success = when {
            !validPath || coordination == null -> false
            parts[1] == "a-ready" && exchange.requestMethod == "POST" -> {
                coordination.deviceAReady.countDown()
                true
            }
            parts[1] == "b-complete" && exchange.requestMethod == "POST" -> {
                coordination.deviceBComplete.countDown()
                true
            }
            parts[1] == "b-complete" && exchange.requestMethod == "GET" ->
                coordination.deviceBComplete.await(90, TimeUnit.SECONDS)
            else -> false
        }
        exchange.sendResponseHeaders(if (success) 204 else 404, -1)
        exchange.close()
    }

    private fun coordinateSync(exchange: HttpExchange) {
        val parts = exchange.requestURI.path.trim('/').split('/')
        val valid = parts.size == 3 &&
            parts[0] == "sync" &&
            SYNC_ACTIONS.contains(parts[1]) &&
            RUN_ID.matches(parts[2])
        val success = if (!valid) {
            false
        } else {
            val latch = syncLatch(parts[2], parts[1])
            when (exchange.requestMethod) {
                "POST" -> {
                    latch.countDown()
                    true
                }
                "GET" -> latch.await(140, TimeUnit.SECONDS)
                else -> false
            }
        }
        exchange.sendResponseHeaders(if (success) 204 else 404, -1)
        exchange.close()
    }

    private fun syncLatch(runId: String, action: String): CountDownLatch {
        check(RUN_ID.matches(runId) && SYNC_ACTIONS.contains(action))
        return syncCoordinations
            .computeIfAbsent(runId) { ConcurrentHashMap() }
            .computeIfAbsent(action) { CountDownLatch(1) }
    }

    override fun close() {
        server.stop(0)
        executor.shutdownNow()
    }

    private companion object {
        val RUN_ID = Regex("[0-9a-f]{20}")
        val CODE = Regex("[0-9]{6}")
        val SYNC_ACTIONS = setOf(
            "a-created-local",
            "host-created-confirmed",
            "b-created-seen",
            "a-online-local",
            "host-online-confirmed",
            "b-online-seen",
            "a-ready-offline",
            "a-offline-online",
            "host-offline-confirmed",
            "b-offline-seen",
            "a-delete-local",
            "host-delete-confirmed",
            "b-deleted-seen",
            "a-final",
            "b-final",
        )
    }

    private class Bug10Coordination {
        val deviceAReady = CountDownLatch(1)
        val deviceBComplete = CountDownLatch(1)
    }
}

private object Task25Schema {
    private val configuredSchema = System.getenv("TASK25_REUSE_SCHEMA")?.takeIf(String::isNotBlank)
    private val schema = configuredSchema ?: "task25_" + UUID.randomUUID().toString().replace("-", "")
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
                if (configuredSchema == null) {
                    statement.execute("CREATE SCHEMA \"$schema\"")
                } else {
                    statement.executeQuery(
                        "SELECT COUNT(*) FROM pg_namespace WHERE nspname = '$schema'",
                    ).use { rows ->
                        check(rows.next() && rows.getLong(1) == 1L) { "TASK25_REUSE_SCHEMA_MISSING" }
                    }
                }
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
        if (configuredSchema != null || System.getenv("TASK25_KEEP_SCHEMA") == "true") {
            println("SYNC_E2E_SCHEMA_RETAINED schema=$schema owner=sync-queue-dual-device-2026-09-16")
            password = ""
            return
        }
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
