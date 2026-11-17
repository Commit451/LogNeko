package com.commit451.logneko

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import org.junit.Assume.assumeFalse
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.test.*

/** Uses a synthetic executable and actual processes/sockets, never the user's SDK or port. */
internal class AdbLifecycleFixture : AutoCloseable {
    val root: Path = Files.createTempDirectory(Path.of(System.getenv("TMPDIR") ?: System.getProperty("java.io.tmpdir")), "adb-lifetime-")
    val port = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
    val environment = mapOf("ADB_SERVER_SOCKET" to "tcp:localhost:$port")
    val executable = root.resolve("fake adb with spaces").toFile().apply {
        writeBytes(AdbLifecycleFixture::class.java.getResourceAsStream("/fake-adb-lifecycle.py")!!.use { it.readBytes() })
        check(setExecutable(true))
    }.absolutePath
    fun gateway(timeout: Long = 5_000) = DesktopAdbGateway(commandTimeoutMillis = timeout, environment = environment)
    fun pids(): List<Long> = root.resolve("server-pids").let { if (Files.exists(it)) Files.readAllLines(it).filter(String::isNotBlank).map(String::toLong) else emptyList() }
    fun readerPid(): Long = Files.readString(root.resolve("reader-pid")).toLong()
    fun isAlive(pid: Long) = ProcessHandle.of(pid).map { it.isAlive }.orElse(false)
    suspend fun waitForServerPid(): Long = withTimeout(5_000) { while (pids().isEmpty()) delay(20); pids().last() }
    suspend fun waitUntilGone(pid: Long) = withTimeout(3_000) { while (isAlive(pid)) delay(20) }
    suspend fun externalServer(): Process {
        val process = ProcessBuilder(executable, "-L", "tcp:localhost:$port", "server", "nodaemon")
            .redirectErrorStream(true).redirectOutput(root.resolve("external-server.log").toFile()).start()
        try {
            withTimeout(5_000) {
                while (runCatching { Socket("127.0.0.1", port).close() }.isFailure) { check(process.isAlive); delay(20) }
            }
        } catch (failure: Throwable) { process.destroyForcibly(); throw failure }
        return process
    }
    override fun close() {
        // Test-fixture cleanup only: all these PIDs were created by this fixture.
        (pids() + runCatching { readerPid() }.getOrNull()).filterNotNull().forEach { pid ->
            ProcessHandle.of(pid).ifPresent { if (it.isAlive) { it.destroyForcibly(); it.onExit().get(3, TimeUnit.SECONDS) } }
        }
        root.toFile().deleteRecursively()
    }
}

class AdbServerLifecycleTest {
    private fun fixture(): AdbLifecycleFixture {
        assumeFalse(System.getProperty("os.name").startsWith("Windows"))
        return AdbLifecycleFixture()
    }

    @Test fun newlyStartedServerIsForegroundAndStopsWithGateway(): Unit = runBlocking {
        fixture().use { fixture ->
            fixture.gateway().use { gateway ->
                assertEquals("fixture-device", gateway.devices(fixture.executable).single().serial)
                val pid = fixture.pids().single()
                assertEquals(ProcessHandle.current().pid(), ProcessHandle.of(pid).get().parent().get().pid())
                gateway.close()
                assertFalse(fixture.isAlive(pid), "close must wait for the owned foreground server")
                gateway.close()
                assertFailsWith<IllegalStateException> { gateway.devices(fixture.executable) }
                assertEquals(listOf(pid), fixture.pids())
            }
        }
    }

    @Test fun existingServerIsBorrowedAndSurvivesClose(): Unit = runBlocking {
        fixture().use { fixture ->
            val external = fixture.externalServer()
            fixture.gateway().use { gateway ->
                gateway.devices(fixture.executable)
                gateway.lines(fixture.executable, "fixture-device").first()
                fixture.waitUntilGone(fixture.readerPid())
                gateway.close()
                assertTrue(external.isAlive)
                assertEquals(listOf(external.pid()), fixture.pids())
            }
        }
    }

    @Test fun simultaneousFirstCommandsStartOnlyOneServer(): Unit = runBlocking {
        fixture().use { fixture ->
            fixture.gateway().use { gateway ->
                (1..8).map { async { gateway.devices(fixture.executable) } }.awaitAll()
                assertEquals(1, fixture.pids().size)
            }
            fixture.waitUntilGone(fixture.pids().single())
        }
    }

    @Test fun lostOwnedServerIsReplacedByAnotherOwnedForegroundProcess(): Unit = runBlocking {
        fixture().use { fixture ->
            fixture.gateway().use { gateway ->
                gateway.devices(fixture.executable)
                val first = fixture.pids().single()
                ProcessHandle.of(first).get().destroyForcibly()
                fixture.waitUntilGone(first)
                gateway.devices(fixture.executable)
                assertEquals(2, fixture.pids().size)
                assertTrue(fixture.isAlive(fixture.pids().last()))
            }
            fixture.pids().forEach { fixture.waitUntilGone(it) }
        }
    }

    @Test fun incompatibleExistingServerIsNotRestarted(): Unit = runBlocking {
        fixture().use { fixture ->
            Files.writeString(fixture.root.resolve("server-version"), "42")
            val external = fixture.externalServer()
            fixture.gateway().use { gateway ->
                val failure = assertFailsWith<IllegalStateException> { gateway.devices(fixture.executable) }
                assertTrue(failure.message.orEmpty().contains("will not restart"))
            }
            assertTrue(external.isAlive)
            assertEquals(listOf(external.pid()), fixture.pids())
            assertFalse(Files.readString(fixture.root.resolve("commands.jsonl")).contains("devices"))
        }
    }

    @Test fun cancellingStartupTerminatesThePendingServer(): Unit = runBlocking {
        fixture().use { fixture ->
            Files.createFile(fixture.root.resolve("stall-start"))
            fixture.gateway().use { gateway ->
                val job = launch { gateway.devices(fixture.executable) }
                val pid = fixture.waitForServerPid()
                job.cancelAndJoin()
                fixture.waitUntilGone(pid)
            }
        }
    }

    @Test fun closeDuringStartupPreventsClientsAndLeavesNoServer(): Unit = runBlocking {
        fixture().use { fixture ->
            Files.createFile(fixture.root.resolve("stall-start"))
            fixture.gateway().use { gateway ->
                val result = async { runCatching { gateway.devices(fixture.executable) } }
                val pid = fixture.waitForServerPid()
                gateway.close()
                assertTrue(result.await().isFailure)
                assertFalse(fixture.isAlive(pid))
                assertFalse(Files.readString(fixture.root.resolve("commands.jsonl")).contains("devices"))
            }
        }
    }

    @Test fun listeningServerCanFinishDeviceDiscoveryBeforeAnsweringVersion(): Unit = runBlocking {
        fixture().use { fixture ->
            Files.createFile(fixture.root.resolve("slow-ready"))
            fixture.gateway().use { gateway ->
                assertEquals("fixture-device", gateway.devices(fixture.executable).single().serial)
                assertEquals(1, fixture.pids().size)
            }
            fixture.waitUntilGone(fixture.pids().single())
        }
    }

    @Test fun startupTimeoutReapsTheServer(): Unit = runBlocking {
        fixture().use { fixture ->
            Files.createFile(fixture.root.resolve("stall-start"))
            fixture.gateway(timeout = 1_000).use { gateway ->
                val failure = assertFailsWith<IllegalStateException> { gateway.devices(fixture.executable) }
                assertTrue(failure.message.orEmpty().contains("did not start in time"))
                fixture.waitUntilGone(fixture.pids().single())
            }
        }
    }

    @Test fun failedStartupDoesNotFallBackToDaemonMode(): Unit = runBlocking {
        fixture().use { fixture ->
            Files.createFile(fixture.root.resolve("fail-start"))
            fixture.gateway().use { gateway ->
                val failure = assertFailsWith<IllegalStateException> { gateway.devices(fixture.executable) }
                assertTrue(failure.message.orEmpty().contains("exit 17"))
                fixture.waitUntilGone(fixture.pids().single())
                assertFalse(Files.readString(fixture.root.resolve("commands.jsonl")).contains("devices"))
            }
        }
    }

    @Test fun allDeviceCommandsUseExplicitEndpointAndBinaryReaderStopsOnClose(): Unit = runBlocking {
        fixture().use { fixture ->
            fixture.gateway().use { gateway ->
                gateway.devices(fixture.executable)
                gateway.metadata(fixture.executable, "fixture-device")
                gateway.clear(fixture.executable, "fixture-device") // Synthetic fixture only.
                val received = CompletableDeferred<LogEntry>()
                val reader = launch { runCatching { gateway.records(fixture.executable, "fixture-device").collect { received.complete(it) } } }
                assertEquals("synthetic lifecycle record", withTimeout(5_000) { received.await() }.message)
                val readerPid = fixture.readerPid()
                gateway.close()
                withTimeout(3_000) { reader.join() }
                assertFalse(fixture.isAlive(readerPid))
                assertFalse(fixture.isAlive(fixture.pids().single()))
            }
        }
    }

    @Test fun missingRemoteServerDoesNotStartALocalServer(): Unit = runBlocking {
        fixture().use { fixture ->
            DesktopAdbGateway(environment = mapOf("ADB_SERVER_SOCKET" to "tcp:127.0.0.2:${fixture.port}")).use { gateway ->
                val failure = assertFailsWith<IllegalStateException> { gateway.devices(fixture.executable) }
                assertTrue(failure.message.orEmpty().contains("configured ADB server is unavailable"))
                assertTrue(fixture.pids().isEmpty())
            }
        }
    }

    @Test fun defaultEndpointUsesNumericLoopbackToDisableClientAutoStart() {
        assertEquals(listOf("-H", "127.0.0.1", "-P", "5037"), AdbServerEndpoint.fromEnvironment(emptyMap()).clientOptions)
    }
    @Test fun explicitSocketWinsOverLegacyHostAndPort() {
        val endpoint = AdbServerEndpoint.fromEnvironment(mapOf("ADB_SERVER_SOCKET" to "tcp:localhost:5678", "ANDROID_ADB_SERVER_PORT" to "9999", "ANDROID_ADB_SERVER_ADDRESS" to "other"))
        assertEquals(AdbServerEndpoint("localhost", 5678), endpoint)
        assertEquals(AdbServerEndpoint("localhost", 5678), AdbServerEndpoint.fromEnvironment(mapOf("ADB_SERVER_SOCKET" to "tcp:5678")))
    }
    @Test fun legacyRemoteAndIpv6EndpointsArePreserved() {
        assertEquals(AdbServerEndpoint("sdk-host", 5678), AdbServerEndpoint.fromEnvironment(mapOf("ANDROID_ADB_SERVER_ADDRESS" to "sdk-host", "ANDROID_ADB_SERVER_PORT" to "5678")))
        val ipv6 = AdbServerEndpoint.fromEnvironment(mapOf("ADB_SERVER_SOCKET" to "tcp:[::1]:5678"))
        assertTrue(ipv6.isLocal)
        assertEquals(listOf("-H", "[::1]", "-P", "5678"), ipv6.clientOptions)
        val remoteIpv6 = AdbServerEndpoint.fromEnvironment(mapOf("ADB_SERVER_SOCKET" to "tcp:[2001:db8::1]:5678"))
        assertFalse(remoteIpv6.isLocal)
        assertEquals(listOf("-H", "[2001:db8::1]", "-P", "5678"), remoteIpv6.clientOptions)
    }
    @Test fun invalidOrUnsupportedEndpointsFailRatherThanUseTheDefaultServer() {
        for (socket in listOf("localfilesystem:/example/adb", "tcp:0", "tcp:65536", "tcp:localhost:bad")) {
            assertFails { AdbServerEndpoint.fromEnvironment(mapOf("ADB_SERVER_SOCKET" to socket)) }
        }
    }
}
