package com.commit451.logneko

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assume.assumeFalse
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.*

class DesktopAdbGatewayTest {
    private fun tempDirectory(): Path = Files.createTempDirectory(Path.of(System.getenv("TMPDIR") ?: System.getProperty("java.io.tmpdir")), "logcat-test-")

    @Test fun androidCliFindsCustomSdkAndRejectsMissingPlatformTools(): Unit = runBlocking {
        assumeFalse(System.getProperty("os.name").startsWith("Windows"))
        val home = tempDirectory().toFile()
        try {
            val sdk = home.resolve("custom SDK")
            val cli = home.resolve(".local/bin/android")
            cli.parentFile.mkdirs()
            cli.writeText("#!/bin/sh\n[ \"${'$'}*\" = \"--no-metrics info\" ] || exit 1\necho 'sdk: $sdk'\n")
            cli.setExecutable(true)
            val broken = home.resolve("adb")
            broken.writeText("#!/bin/sh\nexit 1\n")
            broken.setExecutable(true)
            DesktopAdbGateway(AdbLocator(mapOf("PATH" to home.path), home.path, systemBins = emptyList())).use { gateway ->
                val missing = assertFails { gateway.resolve("") }
                assertContains(missing.message.orEmpty(), "Platform-Tools")
                val adb = sdk.resolve("platform-tools/adb")
                adb.parentFile.mkdirs()
                adb.writeText("#!/bin/sh\necho 'Android Debug Bridge version 1.0.41'\n")
                adb.setExecutable(true)
                assertEquals(adb.canonicalPath, gateway.resolve(""))
                assertFails { gateway.resolve(broken.path) }
            }
        } finally { home.deleteRecursively() }
    }

    @Test fun sdkEnvironmentPathsPrecedePath() {
        val candidates = AdbLocator(mapOf("ANDROID_HOME" to "/sdk home", "ANDROID_SDK_ROOT" to "/second", "PATH" to "/bin"), "/home/test", "Linux").candidates("")
        assertEquals("/sdk home/platform-tools/adb", candidates.first().invariantSeparatorsPath)
        assertEquals("/second/platform-tools/adb", candidates[1].invariantSeparatorsPath)
    }
    @Test fun finderLaunchCanDiscoverDefaultMacSdk() {
        assertTrue(AdbLocator(emptyMap(), "/Users/test", "Mac OS X").candidates("").any { it.invariantSeparatorsPath == "/Users/test/Library/Android/sdk/platform-tools/adb" })
    }
    @Test fun windowsCliDiscoveryDoesNotProbeSharedProgramData() {
        val cliPaths = AdbLocator(mapOf("ProgramData" to "C:/Shared"), "C:/Users/test", "Windows 11")
            .androidClis().map { it.invariantSeparatorsPath }
        assertTrue("C:/Users/test/AppData/AndroidCLI/android.exe" in cliPaths)
        assertFalse(cliPaths.any { it.startsWith("C:/Shared/") })
    }

    @Test fun windowsUsesExeAndLocalAppData() {
        assertTrue(AdbLocator(mapOf("LOCALAPPDATA" to "C:/Local"), "C:/Users/test", "Windows 11").candidates("").any { it.invariantSeparatorsPath == "C:/Local/Android/Sdk/platform-tools/adb.exe" })
    }
    @Test fun explicitPathDoesNotSilentlyFallBack() {
        assertEquals(listOf("/not/a/real/adb"), AdbLocator().candidates("/not/a/real/adb").map { it.invariantSeparatorsPath })
        assertFailsWith<IllegalStateException> { AdbLocator().find("/not/a/real/adb") }
    }
    @Test fun expandsTildeAndSdkDirectory() {
        val root = tempDirectory()
        try {
            val tools = Files.createDirectories(root.resolve("platform-tools"))
            val adb = Files.writeString(tools.resolve("adb"), "fixture").toFile(); adb.setExecutable(true)
            assertEquals(adb.canonicalFile, AdbLocator(home = root.toString(), os = "Linux").find("~/"))
        } finally { root.toFile().deleteRecursively() }
    }
    @Test fun subprocessArgumentsAreNotShellExpanded() = runBlocking {
        assumeFalse(System.getProperty("os.name").startsWith("Windows"))
        val output = DesktopAdbGateway().command(listOf("/usr/bin/printf", "%s", "literal ; $(touch should-not-exist) and spaces"))
        assertEquals("literal ; $(touch should-not-exist) and spaces", output)
    }
    @Test fun nonzeroExitIsReported() = runBlocking {
        assumeFalse(System.getProperty("os.name").startsWith("Windows"))
        val error = assertFailsWith<IllegalStateException> { DesktopAdbGateway().command(listOf("/bin/sh", "-c", "printf 'fixture error'; exit 7")) }
        assertEquals("fixture error", error.message)
    }
    @Test fun timedOutCommandBecomesActionableErrorAndTerminatesChild() = runBlocking {
        assumeFalse(System.getProperty("os.name").startsWith("Windows"))
        val before = ProcessHandle.current().descendants().map { it.pid() }.toList().toSet()
        val error = assertFailsWith<IllegalStateException> { DesktopAdbGateway(commandTimeoutMillis = 100).command(listOf("/bin/sleep", "30")) }
        assertTrue(error.message.orEmpty().contains("did not respond"))
        delay(150)
        assertFalse(ProcessHandle.current().descendants().anyMatch { it.pid() !in before && it.info().command().orElse("").endsWith("/sleep") })
    }
    @Test fun callerTimeoutRemainsCancellation(): Unit = runBlocking {
        assumeFalse(System.getProperty("os.name").startsWith("Windows"))
        val gateway = DesktopAdbGateway()
        try {
            assertFailsWith<TimeoutCancellationException> {
                withTimeout(100) { gateway.command(listOf("/bin/sleep", "30")) }
            }
        } finally { gateway.close() }
    }
    @Test fun closedClientRefusesNewSubprocesses() = runBlocking {
        val gateway = DesktopAdbGateway()
        gateway.close()
        val error = assertFailsWith<IllegalStateException> { gateway.command(listOf("does-not-run")) }
        assertEquals("ADB client is closed.", error.message)
    }
    @Test fun streamingProcessStopsWhenCollectorCancels() = runBlocking {
        assumeFalse(System.getProperty("os.name").startsWith("Windows"))
        AdbLifecycleFixture().use { fixture ->
            fixture.gateway().use { gateway ->
                val line = withTimeout(5000) { gateway.lines(fixture.executable, "serial with spaces").first() }
                assertTrue(line.contains("synthetic lifecycle record"))
                fixture.waitUntilGone(fixture.readerPid())
            }
        }
    }
}
