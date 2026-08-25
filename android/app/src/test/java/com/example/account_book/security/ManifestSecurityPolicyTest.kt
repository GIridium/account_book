package com.example.account_book.security

import com.example.account_book.network.ApprovedOriginPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import java.io.FileInputStream
import java.util.Properties
import javax.xml.parsers.DocumentBuilderFactory

class ManifestSecurityPolicyTest {
    @Test
    fun approvedOriginPolicyIsHttpsOnlyExceptExactDebugLoopbackOrigins() {
        val testReleaseAllowlist = setOf("https://api.example.invalid/")
        assertRejected("https://api.example.invalid/", isDebuggable = false)
        assertEquals(
            "https://api.example.invalid/",
            ApprovedOriginPolicy.requireApproved(
                origin = "https://api.example.invalid/",
                isDebuggable = false,
                releaseHttpsOrigins = testReleaseAllowlist,
            ).toString(),
        )
        assertEquals(
            "https://api.example.invalid/",
            ApprovedOriginPolicy.requireApproved(
                origin = "https://api.example.invalid:443/",
                isDebuggable = false,
                releaseHttpsOrigins = testReleaseAllowlist,
            ).toString(),
        )
        listOf(
            "https://other.example.invalid/",
            "https://api.example.invalid:8443/",
            "https://api.example.invalid.evil.invalid/",
            "https://sub.api.example.invalid/",
        ).forEach { origin ->
            assertRejected(origin, isDebuggable = false, releaseHttpsOrigins = testReleaseAllowlist)
        }
        listOf(
            "http://10.0.2.2:8080/",
            "http://localhost:8080/",
            "http://127.0.0.1:8080/",
            "http://[::1]:8080/",
        ).forEach { origin ->
            assertEquals(origin, ApprovedOriginPolicy.requireApproved(origin, true).toString())
            assertRejected(origin, isDebuggable = false)
        }

        listOf(
            "http://10.0.2.2/",
            "http://10.0.2.2:8081/",
            "http://10.0.2.2.example:8080/",
            "http://localhost.:8080/",
            "http://2130706433:8080/",
            "http://0177.0.0.1:8080/",
            "http://user@127.0.0.1:8080/",
            "http://192.168.1.10:8080/",
            "https://api.example.invalid:8443/",
            "https://api.example.invalid/path",
            "https://api.example.invalid/?query=value",
            "https://api.example.invalid/#fragment",
            "https://user@api.example.invalid/",
            "not-an-origin",
        ).forEach { origin -> assertRejected(origin, isDebuggable = true) }
    }

    @Test
    fun releaseClientHasNoFabricatedOrCleartextFallbackOrigin() {
        assertFalse(productionFile("network/RetrofitClient.kt").exists())
        assertFalse(productionFile("network/ApiService.kt").exists())
        val factory = productionFile("network/client/ApiClientFactory.kt").readText()
        assertTrue(factory.contains("ApprovedOriginPolicy.requireApproved"))
        assertTrue(factory.contains("followRedirects(false)"))
        assertTrue(factory.contains("followSslRedirects(false)"))
        assertFalse(factory.contains("HttpLoggingInterceptor"))
    }

    @Test
    fun mergedAndPackagedManifestsAreFailClosed() {
        val debug = mergedApplication("debug", "processDebugMainManifest")
        val release = mergedApplication("release", "processReleaseMainManifest")

        listOf(debug, release).forEach { application ->
            assertEquals("false", application.androidAttribute("allowBackup"))
            assertEquals("false", application.androidAttribute("usesCleartextTraffic"))
            assertEquals("@xml/network_security_config", application.androidAttribute("networkSecurityConfig"))
            assertEquals("com.example.account_book.AccountBookApplication", application.androidAttribute("name"))
        }

        val packagedDebug = dumpXml(debugApk(), "AndroidManifest.xml")
        val packagedRelease = dumpXml(releaseApk(), "AndroidManifest.xml")
        listOf(packagedDebug, packagedRelease).forEach { manifest ->
            assertTrue(manifest.contains("allowBackup") && manifest.contains("=false"))
            assertTrue(manifest.contains("usesCleartextTraffic") && manifest.contains("=false"))
            assertTrue(manifest.contains("networkSecurityConfig"))
            assertTrue(manifest.contains("com.example.account_book.AccountBookApplication"))
        }
    }

    @Test
    fun mergedAndPackagedBuildIdentitiesAreIsolated() {
        val mergedDebug = mergedManifest("debug", "processDebugMainManifest")
        val mergedRelease = mergedManifest("release", "processReleaseMainManifest")
        assertEquals(CUTOVER_APPLICATION_ID, mergedDebug.getAttribute("package"))
        assertEquals(STABLE_APPLICATION_ID, mergedRelease.getAttribute("package"))

        val debugApplication = mergedDebug.getElementsByTagName("application").item(0) as Element
        val releaseApplication = mergedRelease.getElementsByTagName("application").item(0) as Element
        listOf(debugApplication, releaseApplication).forEach { application ->
            assertEquals("com.example.account_book.AccountBookApplication", application.androidAttribute("name"))
            val activity = application.getElementsByTagName("activity").item(0) as Element
            assertEquals("com.example.account_book.MainActivity", activity.androidAttribute("name"))
        }

        val debugBadging = dumpBadging(debugApk())
        val releaseBadging = dumpBadging(releaseApk())
        assertTrue(debugBadging.lineSequence().any { it.startsWith("package: name='$CUTOVER_APPLICATION_ID'") })
        assertTrue(releaseBadging.lineSequence().any { it.startsWith("package: name='$STABLE_APPLICATION_ID'") })
        assertTrue(debugBadging.lineSequence().any { it == "application-label:'$CUTOVER_LABEL'" })
        assertTrue(releaseBadging.lineSequence().any { it == "application-label:'$STABLE_LABEL'" })

        val debugPackagedManifest = dumpXml(debugApk(), "AndroidManifest.xml")
        val releasePackagedManifest = dumpXml(releaseApk(), "AndroidManifest.xml")
        listOf(debugPackagedManifest, releasePackagedManifest).forEach { manifest ->
            assertTrue(manifest.contains("com.example.account_book.AccountBookApplication"))
            assertTrue(manifest.contains("com.example.account_book.MainActivity"))
        }

        val namespaceDeclarations = Regex("""(?m)^\s*namespace\s*=\s*\"([^\"]+)\"\s*$""")
            .findAll(File(androidRoot(), "app/build.gradle.kts").readText())
            .map { it.groupValues[1] }
            .toList()
        assertEquals(listOf(STABLE_APPLICATION_ID), namespaceDeclarations)
    }

    @Test
    fun compiledNetworkConfigurationAllowsOnlyDebugLoopbackCleartext() {
        val debug = dumpXml(debugApk(), NETWORK_CONFIG)
        val release = dumpXml(releaseApk(), NETWORK_CONFIG)

        assertTrue(debug.contains("base-config") && debug.contains("cleartextTrafficPermitted") && debug.contains("=false"))
        assertEquals(1, debug.countOccurrences("E: domain-config"))
        assertEquals(4, debug.countOccurrences("E: domain "))
        listOf("10.0.2.2", "localhost", "127.0.0.1", "::1").forEach { host ->
            assertTrue("Missing approved debug host", debug.contains(host))
        }
        listOf("192.168.", "10.*", "*", "includeSubdomains=true") .forEach { forbidden ->
            assertFalse("Debug policy contains a broad host rule", debug.contains(forbidden))
        }

        assertTrue(release.contains("base-config") && release.contains("cleartextTrafficPermitted") && release.contains("=false"))
        assertEquals(0, release.countOccurrences("E: domain-config"))
        assertEquals(0, release.countOccurrences("E: domain "))
        listOf("10.0.2.2", "localhost", "127.0.0.1", "::1").forEach { debugOnlyHost ->
            assertFalse("Debug host leaked into release", release.contains(debugOnlyHost))
        }
    }

    @Test
    fun compiledBackupRulesExcludeEveryPrivateDomainForCloudAndTransfer() {
        val fullBackup = dumpXml(releaseApk(), "res/xml/backup_rules.xml")
        val extraction = dumpXml(releaseApk(), "res/xml/data_extraction_rules.xml")

        assertEquals(9, fullBackup.countOccurrences("E: exclude"))
        assertEquals(0, fullBackup.countOccurrences("E: include"))
        assertEquals(2, extraction.countOccurrences("E: cloud-backup") + extraction.countOccurrences("E: device-transfer"))
        assertEquals(18, extraction.countOccurrences("E: exclude"))
        assertEquals(0, extraction.countOccurrences("E: include"))
        PRIVATE_DOMAINS.forEach { domain ->
            assertTrue("Legacy backup rules omit a private domain", fullBackup.contains("Raw: \"$domain\""))
            assertTrue("Data extraction rules omit a private domain", extraction.countOccurrences("Raw: \"$domain\"") >= 2)
        }
        assertTrue(fullBackup.countOccurrences("Raw: \".\"") >= PRIVATE_DOMAINS.size)
        assertTrue(extraction.countOccurrences("Raw: \".\"") >= PRIVATE_DOMAINS.size * 2)
    }

    private fun mergedApplication(variant: String, task: String): Element {
        return mergedManifest(variant, task).getElementsByTagName("application").item(0) as Element
    }

    private fun mergedManifest(variant: String, task: String): Element {
        val file = File(androidRoot(), "app/build/intermediates/merged_manifest/$variant/$task/AndroidManifest.xml")
        assertTrue("Required merged manifest does not exist", file.isFile)
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            setFeature("http://xml.org/sax/features/external-general-entities", false)
            setFeature("http://xml.org/sax/features/external-parameter-entities", false)
            setAttribute("http://javax.xml.XMLConstants/property/accessExternalDTD", "")
            setAttribute("http://javax.xml.XMLConstants/property/accessExternalSchema", "")
        }
        return factory.newDocumentBuilder().parse(file).documentElement
    }

    private fun Element.androidAttribute(name: String): String =
        getAttributeNS(ANDROID_NAMESPACE, name)

    private fun dumpXml(apk: File, xmlPath: String): String {
        assertTrue("Required APK does not exist", apk.isFile)
        val packagedPath = if (xmlPath.startsWith("res/xml/")) {
            val resourceName = xmlPath.substringAfterLast('/').removeSuffix(".xml")
            val resources = runAapt("dump", "resources", apk.absolutePath)
            val resourceLine = resources.lines().indexOfFirst { it.trim().endsWith("xml/$resourceName") }
            if (resourceLine < 0) throw AssertionError("Required compiled XML resource is absent")
            resources.lines().drop(resourceLine + 1).firstOrNull { it.contains("(file)") }
                ?.substringAfter("(file) ")
                ?.substringBefore(" type=XML")
                ?: throw AssertionError("Required compiled XML resource has no packaged file")
        } else {
            xmlPath
        }
        return runAapt("dump", "xmltree", apk.absolutePath, "--file", packagedPath)
    }

    private fun dumpBadging(apk: File): String {
        assertTrue("Required APK does not exist", apk.isFile)
        return runAapt("dump", "badging", apk.absolutePath)
    }

    private fun runAapt(vararg arguments: String): String {
        val process = ProcessBuilder(aapt2().absolutePath, *arguments)
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader().use { it.readText() }
        if (process.waitFor() != 0) fail("Required compiled APK metadata is missing or unreadable")
        return output
    }

    private fun aapt2(): File {
        val localProperties = File(androidRoot(), "local.properties")
        val configuredSdk = if (localProperties.isFile) {
            Properties().apply {
                FileInputStream(localProperties).use(::load)
            }.getProperty("sdk.dir")
        } else {
            System.getenv("ANDROID_HOME") ?: System.getenv("ANDROID_SDK_ROOT")
        }
        val sdk = File(requireNotNull(configuredSdk) { "ANDROID_SDK_NOT_CONFIGURED" })
        val executable = if (System.getProperty("os.name").startsWith("Windows")) "aapt2.exe" else "aapt2"
        return File(sdk, "build-tools").listFiles().orEmpty()
            .filter(File::isDirectory)
            .sortedByDescending { it.name }
            .map { File(it, executable) }
            .firstOrNull(File::isFile)
            ?: error("AAPT2_NOT_AVAILABLE")
    }

    private fun debugApk(): File = File(androidRoot(), "app/build/outputs/apk/debug/app-debug.apk")

    private fun releaseApk(): File {
        val directory = File(androidRoot(), "app/build/outputs/apk/release")
        return directory.listFiles().orEmpty().singleOrNull { it.extension == "apk" }
            ?: File(directory, "app-release-unsigned.apk")
    }

    private fun androidRoot(): File = generateSequence(File(System.getProperty("user.dir")).canonicalFile) { it.parentFile }
        .first { File(it, "app/src/main").isDirectory }

    private fun productionFile(relative: String): File =
        File(androidRoot(), "app/src/main/java/com/example/account_book/$relative")

    private fun String.countOccurrences(value: String): Int = windowed(value.length).count { it == value }

    private fun assertRejected(
        origin: String,
        isDebuggable: Boolean,
        releaseHttpsOrigins: Set<String> = emptySet(),
    ) {
        try {
            ApprovedOriginPolicy.requireApproved(origin, isDebuggable, releaseHttpsOrigins)
            fail("Unapproved origin was accepted")
        } catch (failure: IllegalArgumentException) {
            assertEquals("UNAPPROVED_ORIGIN", failure.message)
        }
    }

    companion object {
        private const val ANDROID_NAMESPACE = "http://schemas.android.com/apk/res/android"
        private const val NETWORK_CONFIG = "res/xml/network_security_config.xml"
        private const val STABLE_APPLICATION_ID = "com.example.account_book"
        private const val CUTOVER_APPLICATION_ID = "com.example.account_book.cutover"
        private const val STABLE_LABEL = "account_book"
        private const val CUTOVER_LABEL = "Account Book Cutover"
        private val PRIVATE_DOMAINS = listOf(
            "root",
            "file",
            "database",
            "sharedpref",
            "external",
            "device_root",
            "device_file",
            "device_database",
            "device_sharedpref",
        )
    }
}
