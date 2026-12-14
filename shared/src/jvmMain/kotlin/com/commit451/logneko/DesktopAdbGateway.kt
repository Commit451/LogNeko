package com.commit451.logneko

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class AdbLocator(
    private val environment: Map<String, String> = System.getenv(),
    private val home: String = System.getProperty("user.home"),
    private val os: String = System.getProperty("os.name"),
    private val systemBins: List<File> = listOf("/opt/homebrew/bin", "/usr/local/bin", "/usr/bin").map(::File),
) {
    private val windows = os.startsWith("Windows", ignoreCase = true)
    internal val adbName = if (windows) "adb.exe" else "adb"

    internal fun androidClis(): List<File> = buildList {
        val name = if (windows) "android.exe" else "android"
        environment["PATH"]?.split(File.pathSeparator)?.map(::File)?.filter { it.isAbsolute }?.forEach { add(File(it, name)) }
        if (windows) {
            add(File(home, "AppData/AndroidCLI/$name"))
            add(File(home, "AppData/Local/Microsoft/WinGet/Links/$name"))
        } else {
            add(File(home, ".local/bin/android"))
            systemBins.forEach { add(File(it, name)) }
        }
    }.distinct()

    fun candidates(override: String): List<File> {
        val executable = adbName
        if (override.isNotBlank()) {
            val expanded = if (override.startsWith("~/")) home + override.drop(1) else override
            val explicit = File(expanded)
            return if (explicit.isDirectory) listOf(File(explicit, executable), File(explicit, "platform-tools/$executable")) else listOf(explicit)
        }
        val paths = buildList {
            environment["ANDROID_HOME"]?.takeIf { it.isNotBlank() }?.let { add(File(it, "platform-tools/$executable")) }
            environment["ANDROID_SDK_ROOT"]?.takeIf { it.isNotBlank() }?.let { add(File(it, "platform-tools/$executable")) }
            environment["PATH"]?.split(File.pathSeparator)?.filter { it.isNotBlank() }?.forEach { add(File(it, executable)) }
            add(File(home, "Library/Android/sdk/platform-tools/$executable"))
            add(File(home, "Android/Sdk/platform-tools/$executable"))
            environment["LOCALAPPDATA"]?.let { add(File(it, "Android/Sdk/platform-tools/$executable")) }
            add(File(home, "AppData/Local/Android/Sdk/platform-tools/$executable"))
            if (!windows) systemBins.forEach { add(File(it, executable)) }
        }
        return paths.distinctBy { it.absolutePath }
    }

    fun find(override: String): File = candidates(override).firstOrNull { it.isFile && it.canExecute() }?.canonicalFile
        ?: error(if (override.isBlank()) "ADB was not found. Install Android SDK Platform-Tools or choose its adb executable in Setup."
        else "No executable adb found at that path. Choose adb, the platform-tools folder, or your SDK folder.")
}

/** Owns its clients and any server it starts; never kills a borrowed ADB server. */
class DesktopAdbGateway(
    private val locator: AdbLocator = AdbLocator(),
    private val commandTimeoutMillis: Long = 10_000,
    environment: Map<String, String> = System.getenv(),
) : AdbGateway, AutoCloseable {
    private val processLock = Any()
    private val children = mutableSetOf<Process>()
    private var closed = false
    private val protocolVersions = ConcurrentHashMap<String, Int>()
    private val server = AdbServerSession(environment, commandTimeoutMillis,
        checkOpen = { synchronized(processLock) { check(!closed) { "ADB client is closed." } } },
        start = { startProcess(it, discardOutput = true) }, release = ::releaseProcess)

    private fun startProcess(arguments: List<String>, mergeErrors: Boolean = false, discardOutput: Boolean = false): Process = synchronized(processLock) {
        check(!closed) { "ADB client is closed." }
        ProcessBuilder(arguments).redirectErrorStream(mergeErrors).apply {
            if (discardOutput) {
                redirectOutput(ProcessBuilder.Redirect.DISCARD)
                redirectError(ProcessBuilder.Redirect.DISCARD)
            }
        }.start().also { children.add(it) }
    }

    private fun releaseProcess(process: Process) = synchronized(processLock) {
        children.remove(process)
        if (process.isAlive) process.destroyForcibly()
    }

    /** Also used by the shutdown hook. Terminate only exact children, never kill-server. */
    override fun close() = synchronized(processLock) {
        closed = true
        children.forEach { if (it.isAlive) it.destroyForcibly() }
        // Do not let the JVM disappear before its foreground server/clients do.
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
        children.forEach {
            val remaining = deadline - System.nanoTime()
            if (remaining > 0) try { it.waitFor(remaining, TimeUnit.NANOSECONDS) }
            catch (_: InterruptedException) { Thread.currentThread().interrupt() }
        }
        children.clear()
    }
    override suspend fun resolve(override: String): String = withContext(Dispatchers.IO) {
        if (override.isNotBlank()) {
            val explicit = locator.find(override).absolutePath
            protocolVersion(explicit)
            return@withContext explicit
        }
        val checked = mutableSetOf<String>()
        suspend fun validate(file: File): String? {
            if (!file.isFile || !file.canExecute()) return null
            return try {
                val path = file.canonicalPath
                if (!checked.add(path)) return null
                protocolVersion(path)
                path
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { null }
        }
        for (file in locator.candidates("")) validate(file)?.let { return@withContext it }
        var status = AndroidCliStatus.MISSING
        for (cli in locator.androidClis()) {
            if (!cli.isFile) continue
            if (status == AndroidCliStatus.MISSING) status = AndroidCliStatus.UNUSABLE
            if (!cli.canExecute()) continue
            val info = try { command(listOf(cli.absolutePath, "--no-metrics", "info")) }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { continue }
            val sdk = info.lineSequence().map { it.trim() }.firstOrNull { it.startsWith("sdk:") }
                ?.substringAfter(':')?.trim()?.let(::File)?.takeIf { it.isAbsolute } ?: continue
            status = AndroidCliStatus.NEEDS_PLATFORM_TOOLS
            validate(File(sdk, "platform-tools/${locator.adbName}"))?.let { return@withContext it }
        }
        throw AndroidSetupRequired(status)
    }

    private suspend fun protocolVersion(adb: String): Int = protocolVersions[adb] ?: run {
        val version = command(listOf(adb, "version"))
        val protocol = Regex("Android Debug Bridge version 1\\.0\\.([0-9]+)").find(version)?.groupValues?.get(1)?.toIntOrNull()
        check(protocol != null) { "The selected executable did not identify itself as Android Debug Bridge." }
        protocolVersions[adb] = protocol
        protocol
    }

    private suspend fun adbArguments(adb: String, arguments: List<String>): List<String> =
        server.clientArguments(adb, protocolVersion(adb)) + arguments

    private suspend fun adbCommand(adb: String, arguments: List<String>, outputLimit: Int = 64 * 1024): String =
        command(adbArguments(adb, arguments), outputLimit)

    override suspend fun devices(adb: String): List<AdbDevice> = DeviceParser.parse(adbCommand(adb, listOf("devices", "-l")))

    override suspend fun metadata(adb: String, serial: String): DeviceMetadata = coroutineScope {
        val packages = async { adbCommand(adb, listOf("-s", serial, "shell", "cmd", "package", "list", "packages", "-U"), 4 * 1024 * 1024) }
        val processes = async { adbCommand(adb, listOf("-s", serial, "shell", "ps", "-A", "-o", "PID,UID,ETIME,NAME"), 4 * 1024 * 1024) }
        val time = adbCommand(adb, listOf("-s", serial, "shell", "date", "+%s")).trim().toLongOrNull()
            ?: error("Device did not return a valid clock value.")
        DeviceMetadataParser.parse(packages.await(), processes.await(), time * 1000L)
    }

    override fun lines(adb: String, serial: String): Flow<String> = stream(
        adb, listOf("-s", serial, "logcat", "-b", "main", "-b", "system", "-b", "crash", "-v", "threadtime", "-T", "2000", "*:V"),
    ) { input -> val reader = input.bufferedReader(); ({ reader.readLine() }) }

    override fun records(adb: String, serial: String): Flow<LogEntry> = stream(
        adb, listOf("-s", serial, "logcat", "-B", "-b", "main", "-b", "system", "-b", "crash", "-T", "2000"),
    ) { input -> val reader = BinaryLogcatReader(input); ({ reader.read() }) }

    private fun <T : Any> stream(adb: String, arguments: List<String>, decoder: (InputStream) -> (() -> T?)): Flow<T> = callbackFlow {
        val process = startProcess(adbArguments(adb, arguments))
        val errors = StringBuilder()
        val stderr = thread(isDaemon = true, name = "logcat-stderr") {
            try { process.errorStream.bufferedReader().useLines { lines -> lines.forEach { line -> synchronized(errors) { if (errors.length < 8192) errors.appendLine(line.take(1024)) } } } }
            catch (_: Exception) { /* Closing a cancelled subprocess closes its pipes. */ }
        }
        val reader = thread(isDaemon = true, name = "logcat-stdout") {
            try {
                process.inputStream.buffered().use { input ->
                    val readNext = decoder(input)
                    while (true) {
                        val record = readNext() ?: break
                        if (trySendBlocking(record).isFailure) return@thread
                    }
                }
                val code = process.waitFor()
                stderr.join(500)
                if (code == 0) close() else close(IllegalStateException(synchronized(errors) { errors.toString().trim().ifEmpty { "adb logcat exited with code $code" } }))
            } catch (e: Exception) { close(e) }
        }
        awaitClose {
            releaseProcess(process)
            reader.interrupt()
            stderr.interrupt()
        }
    }.flowOn(Dispatchers.IO)

    internal suspend fun command(arguments: List<String>, outputLimit: Int = 64 * 1024): String = withContext(Dispatchers.IO) {
        val process = startProcess(arguments, mergeErrors = true)
        val text = StringBuilder()
        var truncated = false
        val reader = thread(isDaemon = true, name = "adb-command-output") {
            try {
                process.inputStream.bufferedReader().useLines { lines -> lines.forEach { line ->
                    synchronized(text) {
                        if (text.length + line.length + 1 <= outputLimit) text.appendLine(line) else truncated = true
                    }
                } }
            } catch (_: Exception) { }
        }
        try {
            val exit = withTimeoutOrNull(commandTimeoutMillis) {
                suspendCancellableCoroutine<Int> { continuation ->
                    continuation.invokeOnCancellation { process.destroyForcibly() }
                    process.onExit().whenComplete { finished, error ->
                        if (error != null) continuation.resumeWithException(error)
                        else continuation.resume(finished.exitValue())
                    }
                }
            } ?: error("ADB did not respond within ${commandTimeoutMillis / 1000.0} seconds. Check the device and SDK connection.")
            reader.join(1_000)
            check(!synchronized(text) { truncated }) { "ADB output exceeded the supported metadata size." }
            val output = synchronized(text) { text.toString().trim() }
            check(exit == 0) { output.ifEmpty { "ADB exited with code $exit" } }
            output
        } finally {
            releaseProcess(process)
            reader.interrupt()
        }
    }
}
