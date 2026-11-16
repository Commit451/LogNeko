package com.commit451.lognekko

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
import kotlin.concurrent.thread
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class AdbLocator(
    private val environment: Map<String, String> = System.getenv(),
    private val home: String = System.getProperty("user.home"),
    private val os: String = System.getProperty("os.name"),
) {
    fun candidates(override: String): List<File> {
        val executable = if (os.startsWith("Windows", ignoreCase = true)) "adb.exe" else "adb"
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
            if (!os.startsWith("Windows", ignoreCase = true)) {
                add(File("/opt/homebrew/bin/adb")); add(File("/usr/local/bin/adb")); add(File("/usr/bin/adb"))
            }
        }
        return paths.distinctBy { it.absolutePath }
    }

    fun find(override: String): File = candidates(override).firstOrNull { it.isFile && it.canExecute() }?.canonicalFile
        ?: error(if (override.isBlank()) "ADB was not found. Install Android SDK Platform-Tools or choose its adb executable in Setup."
        else "No executable adb found at that path. Choose adb, the platform-tools folder, or your SDK folder.")
}

/** Uses argument lists and fixed read-only device commands; never kills the user's ADB server. */
class DesktopAdbGateway(private val locator: AdbLocator = AdbLocator(), private val commandTimeoutMillis: Long = 10_000) : AdbGateway, AutoCloseable {
    private val processLock = Any()
    private val children = mutableSetOf<Process>()
    private var closed = false

    private fun startProcess(arguments: List<String>, mergeErrors: Boolean = false): Process = synchronized(processLock) {
        check(!closed) { "ADB client is closed." }
        ProcessBuilder(arguments).redirectErrorStream(mergeErrors).start().also { children.add(it) }
    }

    private fun releaseProcess(process: Process) = synchronized(processLock) {
        children.remove(process)
        if (process.isAlive) process.destroyForcibly()
    }

    /** Also called by the desktop shutdown hook, so even SIGTERM leaves no logcat child. */
    override fun close() = synchronized(processLock) {
        closed = true
        children.forEach { if (it.isAlive) it.destroyForcibly() }
        children.clear()
    }
    override suspend fun resolve(override: String): String = withContext(Dispatchers.IO) {
        val executable = locator.find(override).absolutePath
        val version = command(listOf(executable, "version"))
        check(version.contains("Android Debug Bridge")) { "The selected executable did not identify itself as Android Debug Bridge." }
        executable
    }

    override suspend fun devices(adb: String): List<AdbDevice> = DeviceParser.parse(command(listOf(adb, "devices", "-l")))

    override suspend fun metadata(adb: String, serial: String): DeviceMetadata = coroutineScope {
        val packages = async { command(listOf(adb, "-s", serial, "shell", "cmd", "package", "list", "packages", "-U"), 4 * 1024 * 1024) }
        val processes = async { command(listOf(adb, "-s", serial, "shell", "ps", "-A", "-o", "PID,UID,ETIME,NAME"), 4 * 1024 * 1024) }
        val time = command(listOf(adb, "-s", serial, "shell", "date", "+%s")).trim().toLongOrNull()
            ?: error("Device did not return a valid clock value.")
        DeviceMetadataParser.parse(packages.await(), processes.await(), time * 1000L)
    }

    override suspend fun clear(adb: String, serial: String) {
        command(listOf(adb, "-s", serial, "logcat", "-b", "main", "-b", "system", "-b", "crash", "-c"))
    }

    override fun lines(adb: String, serial: String): Flow<String> = stream(
        listOf(adb, "-s", serial, "logcat", "-b", "main", "-b", "system", "-b", "crash", "-v", "threadtime", "-T", "2000", "*:V"),
    ) { input -> val reader = input.bufferedReader(); ({ reader.readLine() }) }

    override fun records(adb: String, serial: String): Flow<LogEntry> = stream(
        listOf(adb, "-s", serial, "logcat", "-B", "-b", "main", "-b", "system", "-b", "crash", "-T", "2000"),
    ) { input -> val reader = BinaryLogcatReader(input); ({ reader.read() }) }

    private fun <T : Any> stream(arguments: List<String>, decoder: (InputStream) -> (() -> T?)): Flow<T> = callbackFlow {
        val process = startProcess(arguments)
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
