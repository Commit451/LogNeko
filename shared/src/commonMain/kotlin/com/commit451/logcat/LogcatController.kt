package com.commit451.logcat

import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

interface AdbGateway {
    suspend fun resolve(override: String): String
    suspend fun devices(adb: String): List<AdbDevice>
    fun lines(adb: String, serial: String): Flow<String>
    suspend fun clear(adb: String, serial: String)
}

enum class Connection { SETUP, IDLE, CONNECTING, LIVE, DISCONNECTED, ERROR }

data class LogcatState(
    val adbPath: String? = null,
    val devices: List<AdbDevice> = emptyList(),
    val selectedSerial: String? = null,
    val connection: Connection = Connection.SETUP,
    val scanning: Boolean = false,
    val clearing: Boolean = false,
    val paused: Boolean = false,
    val follow: Boolean = true,
    val filter: LogFilter = LogFilter(),
    val visible: List<LogEntry> = emptyList(),
    val retained: Int = 0,
    val evicted: Long = 0,
    val error: String? = null,
    val notice: String? = null,
) {
    val selectedDevice: AdbDevice? get() = devices.firstOrNull { it.serial == selectedSerial }
}

/** State mutations are confined to [dispatcher]; the desktop uses Swing's main dispatcher. */
class LogcatController(
    private val gateway: AdbGateway,
    dispatcher: CoroutineDispatcher = Dispatchers.Main,
    private val filterDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val saveAdbOverride: (String) -> Unit = {},
    private val buffer: LogBuffer = LogBuffer(),
) {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val mutableState = MutableStateFlow(LogcatState())
    val state: StateFlow<LogcatState> = mutableState.asStateFlow()
    private val operations = Mutex()
    private var streamJob: Job? = null
    private var discoveryJob: Job? = null
    private var filterJob: Job? = null
    private var nextId = 0L
    private var clearEpoch = 0L
    private var frozenRows: List<LogEntry>? = null
    private var started = false
    private var reconnectBlocked = false
    private data class IncomingLine(val epoch: Long, val text: String)

    fun start(override: String = "") {
        if (started) return
        started = true
        configureAdb(override)
        discoveryJob = scope.launch {
            while (isActive) { delay(3_000); refreshNow() }
        }
    }

    fun configureAdb(override: String = "") = scope.launch {
        operations.withLock {
            mutableState.update { it.copy(scanning = true, error = null) }
            try {
                val resolved = gateway.resolve(override.trim())
                reconnectBlocked = false
                stopStream()
                resetBuffer()
                mutableState.update { it.copy(adbPath = resolved, connection = Connection.IDLE, selectedSerial = null, devices = emptyList()) }
                saveAdbOverride(override.trim())
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { mutableState.update { it.copy(error = e.message ?: "Could not find adb.") } }
            finally { mutableState.update { it.copy(scanning = false) } }
        }
        refreshNow()
    }

    fun refresh() = scope.launch { reconnectBlocked = false; refreshNow() }

    private suspend fun refreshNow() {
        if (!operations.tryLock()) return
        try {
            val adb = state.value.adbPath ?: return
            mutableState.update { it.copy(scanning = true) }
            val devices = gateway.devices(adb)
            mutableState.update { it.copy(devices = devices) }
            val selected = state.value.selectedSerial
            val device = devices.firstOrNull { it.serial == selected }
            when {
                selected == null -> devices.firstOrNull { it.online }?.let { connect(it.serial) }
                device?.online != true -> {
                    stopStream()
                    mutableState.update { it.copy(connection = Connection.DISCONNECTED) }
                }
                streamJob?.isActive != true && !reconnectBlocked -> connect(selected)
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            stopStream()
            mutableState.update { it.copy(connection = Connection.ERROR, error = e.message ?: "Could not list devices.") }
        } finally {
            mutableState.update { it.copy(scanning = false) }
            operations.unlock()
        }
    }

    fun selectDevice(serial: String) = scope.launch {
        operations.withLock {
            if (state.value.devices.none { it.serial == serial && it.online }) return@withLock
            if (state.value.selectedSerial == serial && streamJob?.isActive == true) return@withLock
            connect(serial)
        }
    }

    private suspend fun connect(serial: String) {
        reconnectBlocked = false
        stopStream()
        resetBuffer()
        mutableState.update { it.copy(selectedSerial = serial, error = null, notice = null) }
        startStream()
    }

    private fun startStream() {
        val adb = state.value.adbPath ?: return
        val serial = state.value.selectedSerial ?: return
        mutableState.update { it.copy(connection = Connection.CONNECTING) }
        streamJob = scope.launch {
            try {
                coroutineScope {
                    val lines = Channel<IncomingLine>(2_048)
                    val producer = launch {
                        try { gateway.lines(adb, serial).collect { lines.send(IncomingLine(clearEpoch, it)) }; lines.close() }
                        catch (e: Throwable) { lines.close(e) }
                    }
                    mutableState.update { it.copy(connection = Connection.LIVE) }
                    try {
                        var ended = false
                        var terminalFailure: Throwable? = null
                        while (isActive && !ended) {
                            val batch = ArrayList<IncomingLine>(256)
                            // Publish at most every 80ms / 1,000 rows instead of recomposing for each line.
                            withTimeoutOrNull(80) {
                                repeat(1_000) {
                                    val result = lines.receiveCatching()
                                    if (result.isClosed) {
                                        terminalFailure = result.exceptionOrNull()
                                        ended = true
                                        return@withTimeoutOrNull
                                    }
                                    batch.add(result.getOrThrow())
                                }
                            }
                            if (batch.isNotEmpty()) {
                                batch.filter { it.epoch == clearEpoch }.forEach { line -> LogParser.parse(line.text, nextId++)?.let(buffer::add) }
                                publish(captureChanged = true)
                            }
                            terminalFailure?.let { throw it }
                        }
                    } finally { producer.cancel(); lines.cancel() }
                }
                mutableState.update { it.copy(connection = Connection.DISCONNECTED, error = "Logcat stopped. Reconnecting automatically…") }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { mutableState.update { it.copy(connection = Connection.ERROR, error = e.message ?: "Logcat failed.") } }
        }
    }

    private suspend fun stopStream() { streamJob?.cancelAndJoin(); streamJob = null }

    fun setFilter(filter: LogFilter) = scope.launch {
        mutableState.update { it.copy(filter = filter) }
        publish()
    }

    fun togglePause() = scope.launch {
        val pause = !state.value.paused
        frozenRows = if (pause) buffer.snapshot() else null
        mutableState.update { it.copy(paused = pause) }
        publish()
    }

    fun toggleFollow() = scope.launch { mutableState.update { it.copy(follow = !it.follow) } }

    /** A local barrier: an in-flight pre-clear batch cannot repopulate the view. */
    fun clearView() = scope.launch {
        clearEpoch++
        buffer.clear()
        if (state.value.paused) frozenRows = emptyList()
        mutableState.update { it.copy(visible = emptyList(), notice = "View cleared. Device logs were not changed.") }
        publish()
    }

    /** Must only be called after the UI confirms the exact selected device. */
    fun clearDevice(expectedSerial: String) = scope.launch {
        operations.withLock {
            val before = state.value
            if (before.clearing || before.selectedSerial != expectedSerial || before.selectedDevice?.online != true) return@withLock
            val adb = before.adbPath ?: return@withLock
            mutableState.update { it.copy(clearing = true, error = null, notice = null) }
            stopStream()
            try {
                gateway.clear(adb, expectedSerial)
                resetBuffer()
                mutableState.update { it.copy(notice = "Device buffers cleared. New logs will continue to arrive.") }
                startStream()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                // Retain the view on a failed clear; never report a successful destructive action.
                reconnectBlocked = true
                mutableState.update { it.copy(connection = Connection.ERROR, error = "Clear failed: ${e.message}. Existing view retained; choose Refresh to reconnect.") }
            } finally { mutableState.update { it.copy(clearing = false) } }
        }
    }

    private fun resetBuffer() {
        clearEpoch++
        buffer.clear()
        frozenRows = null
        filterJob?.cancel()
        mutableState.update { it.copy(visible = emptyList(), retained = 0, evicted = 0, paused = false) }
    }

    private fun publish(captureChanged: Boolean = false) {
        mutableState.update { it.copy(retained = buffer.size, evicted = buffer.evicted) }
        if (captureChanged && state.value.paused) return
        val snapshot = frozenRows ?: buffer.snapshot()
        val filter = state.value.filter
        filterJob?.cancel()
        filterJob = scope.launch {
            val filtered = withContext(filterDispatcher) { if (!filter.active) snapshot else snapshot.filter(filter::matches) }
            ensureActive()
            mutableState.update { it.copy(visible = filtered) }
        }
    }

    fun dismissMessage() = scope.launch { mutableState.update { it.copy(error = null, notice = null) } }
    fun close() { scope.cancel() }
}
