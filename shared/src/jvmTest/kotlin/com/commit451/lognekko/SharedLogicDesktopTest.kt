package com.commit451.lognekko

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assume.assumeFalse
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.*

class DesktopAdbGatewayTest {
    private fun tempDirectory(): Path = Files.createTempDirectory(Path.of(System.getenv("TMPDIR") ?: System.getProperty("java.io.tmpdir")), "logcat-test-")

    @Test fun sdkEnvironmentPathsPrecedePath() {
        val candidates = AdbLocator(mapOf("ANDROID_HOME" to "/sdk home", "ANDROID_SDK_ROOT" to "/second", "PATH" to "/bin"), "/home/test", "Linux").candidates("")
        assertEquals("/sdk home/platform-tools/adb", candidates.first().invariantSeparatorsPath)
        assertEquals("/second/platform-tools/adb", candidates[1].invariantSeparatorsPath)
    }
    @Test fun finderLaunchCanDiscoverDefaultMacSdk() {
        assertTrue(AdbLocator(emptyMap(), "/Users/test", "Mac OS X").candidates("").any { it.invariantSeparatorsPath == "/Users/test/Library/Android/sdk/platform-tools/adb" })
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
        val root = tempDirectory()
        try {
            val pidFile = root.resolve("pid")
            val script = Files.writeString(root.resolve("fake adb with spaces"), "#!/bin/sh\nprintf '%s' \"\$\$\" > '${pidFile}'\nprintf '11-16 12:34:56.789 1 2 I Test: fixture\\n'\nexec /bin/sleep 30\n").toFile()
            script.setExecutable(true)
            val line = withTimeout(5000) { DesktopAdbGateway().lines(script.absolutePath, "serial with spaces").first() }
            assertTrue(line.contains("fixture"))
            val pid = Files.readString(pidFile).toLong()
            withTimeout(3000) { while (ProcessHandle.of(pid).map { it.isAlive }.orElse(false)) delay(20) }
        } finally { root.toFile().deleteRecursively() }
    }
}
