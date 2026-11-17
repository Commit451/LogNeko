package com.commit451.logneko

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.DataInputStream
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException

/** Explicit endpoints prevent adb clients from silently starting a detached daemon. */
internal data class AdbServerEndpoint(val host: String, val port: Int) {
    val isLocal: Boolean get() = host in setOf("localhost", "127.0.0.1", "::1")
    private val clientHost: String get() = when {
        host == "localhost" -> "127.0.0.1"
        ':' in host -> "[$host]"
        else -> host
    }
    // ADB treats numeric loopback as an explicit remote endpoint: a missing server
    // is an error, not an invitation to fork-server. Do not use -H localhost here.
    val clientOptions: List<String> get() = listOf("-H", clientHost, "-P", port.toString())
    val listenSocket: String get() = if (host == "::1") "tcp:[::1]:$port" else "tcp:localhost:$port"

    companion object {
        fun fromEnvironment(environment: Map<String, String>): AdbServerEndpoint {
            val spec = environment["ADB_SERVER_SOCKET"]?.takeIf { it.isNotBlank() }
            val host: String
            val port: String
            if (spec != null) {
                val match = Regex("tcp:(?:\\[([^]]+)\\]:|([^:]+):)?([0-9]+)").matchEntire(spec)
                    ?: error("LogNeko requires a TCP ADB_SERVER_SOCKET, for example tcp:localhost:5037. No server was started.")
                host = match.groupValues[1].ifEmpty { match.groupValues[2] }.ifEmpty { "localhost" }
                port = match.groupValues[3]
            } else {
                host = environment["ANDROID_ADB_SERVER_ADDRESS"]?.takeIf { it.isNotBlank() }?.removeSurrounding("[", "]") ?: "localhost"
                port = environment["ANDROID_ADB_SERVER_PORT"]?.takeIf { it.isNotBlank() } ?: "5037"
            }
            val number = port.toIntOrNull()
            require(number != null && number in 1..65535) { "Invalid ADB server port: $port" }
            return AdbServerEndpoint(host, number)
        }
    }
}

/**
 * Borrow an existing server, or retain a foreground server as an owned child.
 * Never use start-server/kill-server: both act on a shared daemon, not our Process.
 * The gateway's process registry also covers shutdown during server startup.
 */
internal class AdbServerSession(
    environment: Map<String, String>,
    private val startupTimeoutMillis: Long,
    private val checkOpen: () -> Unit,
    private val start: (List<String>) -> Process,
    private val release: (Process) -> Unit,
) {
    private val endpoint by lazy { AdbServerEndpoint.fromEnvironment(environment) }
    private val mutex = Mutex()
    private var ownedServer: Process? = null

    suspend fun clientArguments(adb: String, protocolVersion: Int): List<String> = withContext(Dispatchers.IO) {
        mutex.withLock {
            checkOpen()
            currentCoroutineContext().ensureActive()
            val existing = serverVersion()
            if (existing != null) {
                requireCompatible(existing, protocolVersion)
            } else {
                check(endpoint.isLocal) { "The configured ADB server is unavailable. Start it on ${endpoint.host}:${endpoint.port} and retry." }
                // A dead server may have been stopped by another SDK tool. Never
                // leave its replacement to an ordinary adb client's auto-launch.
                ownedServer?.let(release)
                ownedServer = null
                val process = start(listOf(adb, "-L", endpoint.listenSocket, "server", "nodaemon"))
                try {
                    val ready = withTimeoutOrNull(startupTimeoutMillis) {
                        while (true) {
                            checkOpen()
                            currentCoroutineContext().ensureActive()
                            // ADB opens its socket before initial device discovery
                            // completes. A short probe timeout is not startup failure.
                            val version = try { serverVersion() } catch (_: SocketTimeoutException) { null }
                            if (version != null) {
                                requireCompatible(version, protocolVersion)
                                break
                            }
                            check(process.isAlive) { "ADB server could not start (exit ${process.exitValue()}). Check your SDK and the server port." }
                            delay(50)
                        }
                        true
                    } ?: false
                    check(ready) { "ADB server did not start in time. Check your SDK and retry." }
                    ownedServer = process
                } catch (failure: Throwable) {
                    release(process)
                    throw failure
                }
            }
            listOf(adb) + endpoint.clientOptions
        }
    }

    private fun requireCompatible(actual: Int, expected: Int) {
        check(actual == expected) {
            "The running ADB server uses protocol $actual, but the selected SDK uses $expected. " +
                "Select the same SDK as your other Android tools; LogNeko will not restart their server."
        }
    }

    /** A read-only smart-socket probe cannot auto-start or replace an ADB server. */
    private fun serverVersion(): Int? = Socket().use { socket ->
        try {
            socket.connect(InetSocketAddress(endpoint.host, endpoint.port), 500)
        } catch (_: ConnectException) {
            return null
        } catch (failure: SocketTimeoutException) {
            error("The configured ADB server is unavailable at ${endpoint.host}:${endpoint.port}: ${failure.message}. No server was started.")
        }
        socket.soTimeout = 500
        val request = "host:version".toByteArray(Charsets.US_ASCII)
        socket.getOutputStream().apply {
            write(request.size.toString(16).padStart(4, '0').toByteArray(Charsets.US_ASCII))
            write(request)
            flush()
        }
        val input = DataInputStream(socket.getInputStream())
        fun readFour(): String = String(ByteArray(4).also(input::readFully), Charsets.US_ASCII)
        check(readFour() == "OKAY" && readFour() == "0004") {
            "The configured ADB server returned an invalid version response. No server was replaced."
        }
        readFour().toIntOrNull(16) ?: error("The configured ADB server returned an invalid protocol version.")
    }
}
