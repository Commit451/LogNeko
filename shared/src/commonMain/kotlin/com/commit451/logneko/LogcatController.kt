package com.commit451.logneko

import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ChannelResult
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

interface AdbGateway {
    suspend fun resolve(override: String): String
    suspend fun devices(adb: String): List<AdbDevice>
    fun lines(adb: String, serial: String): Flow<String>
    fun records(adb: String, serial: String): Flow<LogEntry> = lines(adb, serial).mapNotNull { LogParser.parse(it, 0) }
    suspend fun metadata(adb: String, serial: String): DeviceMetadata = DeviceMetadata()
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
    val visibleColumns: Set<LogColumn> = LogColumn.defaults,
    val includeDateInTime: Boolean = true,
    val softWrap: Boolean = false,
    val softWrapForced: Boolean = false,
    val viewSettingsError: String? = null,
    val columnSettingsError: String? = null,
    val filterSettingsError: String? = null,
    val visible: List<LogEntry> = emptyList(),
    val retained: Int = 0,
    val evicted: Long = 0,
    val error: String? = null,
    val notice: String? = null,
    val queryError: String? = null,
    val metadataWarning: String? = null,
    val savedFilters: List<SavedLogFilter> = emptyList(),
    val availablePackages: List<String> = emptyList(),
    val availableProcesses: List<String> = emptyList(),
    val availableTags: List<String> = emptyList(),
) {
    val selectedDevice: AdbDevice? get() = devices.firstOrNull { it.serial == selectedSerial }
    val effectiveSoftWrap: Boolean get() = softWrap || softWrapForced
}

/** State mutations are confined to [dispatcher]; the desktop uses Swing's main dispatcher. */
class LogcatController(
    private val gateway: AdbGateway,
    dispatcher: CoroutineDispatcher = Dispatchers.Main,
    private val filterDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val saveAdbOverride: (String) -> Unit = {},
    private val buffer: LogBuffer = LogBuffer(),
    initialSavedFilters: List<SavedLogFilter> = emptyList(),
    private val saveFilters: suspend (List<SavedLogFilter>) -> Unit = {},
    private val clock: () -> Long = ::currentLogTimeMillis,
    initialVisibleColumns: Set<LogColumn> = LogColumn.defaults,
    private val saveVisibleColumns: (Set<LogColumn>) -> Unit = {},
    initialIncludeDateInTime: Boolean = true,
    private val saveIncludeDateInTime: (Boolean) -> Unit = {},
    initialSoftWrap: Boolean = false,
    private val saveSoftWrap: (Boolean) -> Unit = {},
    initialFilter: LogFilter = LogFilter(),
    private val saveActiveFilter: suspend (LogFilter) -> Unit = {},
) {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val mutableState = MutableStateFlow(LogcatState(
        filter = initialFilter,
        queryError = initialFilter.validation,
        savedFilters = initialSavedFilters.toList(),
        visibleColumns = initialVisibleColumns.toSet(),
        includeDateInTime = initialIncludeDateInTime,
        softWrap = initialSoftWrap,
    ))
    val state: StateFlow<LogcatState> = mutableState.asStateFlow()
    private val operations = Mutex()
    private val filterSettingsWrites = Mutex()
    private var filterEditGeneration = 0L
    private var streamJob: Job? = null
    private var discoveryJob: Job? = null
    private var filterJob: Job? = null
    private var metadataJob: Job? = null
    private var ageJob: Job? = null
    private var sessionGeneration = 0L
    private var filterGeneration = 0L
    private var pendingRender = false
    private var deviceMetadata = DeviceMetadata()
    private val knownTags = linkedSetOf<String>()
    private var nextId = 0L
    private var clearEpoch = 0L
    private var frozenRows: List<LogEntry>? = null
    private var frozenAtMillis: Long? = null
    private var started = false
    private var reconnectBlocked = false
    private data class IncomingLine(val epoch: Long, val record: LogEntry)

    fun start(override: String = "") {
        if (started) return
        started = true
        configureAdb(override)
        discoveryJob = scope.launch {
            while (isActive) { delay(3_000); refreshNow() }
        }
        ageJob = scope.launch {
            while (isActive) {
                delay(1_000)
                if (!state.value.paused && state.value.filter.compiled.hasAge) publish()
            }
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

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun startStream() {
        val adb = state.value.adbPath ?: return
        val serial = state.value.selectedSerial ?: return
        val generation = ++sessionGeneration
        metadataJob = scope.launch {
            while (isActive) {
                try {
                    val snapshot = gateway.metadata(adb, serial)
                    ensureActive()
                    if (generation != sessionGeneration) return@launch
                    deviceMetadata = snapshot
                    val changed = buffer.enrich(snapshot::enrich)
                    frozenRows = frozenRows?.map(snapshot::enrich)
                    mutableState.update { it.copy(metadataWarning = null, availablePackages = snapshot.installedPackages.sorted(), availableProcesses = snapshot.processes.values.map { p -> p.name }.distinct().sorted()) }
                    if (changed || frozenRows != null) publish()
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    if (generation == sessionGeneration) mutableState.update { it.copy(metadataWarning = "Package/process metadata unavailable: ${e.message}") }
                }
                delay(2_000)
            }
        }
        mutableState.update { it.copy(connection = Connection.CONNECTING) }
        streamJob = scope.launch {
            try {
                coroutineScope {
                    val lines = Channel<IncomingLine>(2_048)
                    val producer = launch {
                        try { gateway.records(adb, serial).collect { lines.send(IncomingLine(clearEpoch, it)) }; lines.close() }
                        catch (e: Throwable) { lines.close(e) }
                    }
                    mutableState.update { it.copy(connection = Connection.LIVE) }
                    try {
                        var ended = false
                        var terminalFailure: Throwable? = null
                        while (isActive && !ended) {
                            val batch = ArrayList<IncomingLine>(256)
                            // Flush every 80ms / 1,000 rows. Select the deadline
                            // instead of cancelling receiveCatching: cancellation
                            // can discard a handed-off row before its receiver
                            // resumes on a busy UI dispatcher.
                            val batchStarted = TimeSource.Monotonic.markNow()
                            while (batch.size < 1_000) {
                                val remaining = 80.milliseconds - batchStarted.elapsedNow()
                                if (!remaining.isPositive()) break
                                val result = select<ChannelResult<IncomingLine>?> {
                                    lines.onReceiveCatching { it }
                                    onTimeout(remaining) { null }
                                } ?: break
                                if (result.isClosed) {
                                    terminalFailure = result.exceptionOrNull()
                                    ended = true
                                    break
                                }
                                batch.add(result.getOrThrow())
                            }
                            if (batch.isNotEmpty()) {
                                batch.filter { it.epoch == clearEpoch }.forEach { line ->
                                    val row = deviceMetadata.enrich(line.record.copy(id = nextId++))
                                    buffer.add(row)
                                    if (row.tag !in knownTags) {
                                        if (knownTags.size >= 512) knownTags.remove(knownTags.first())
                                        knownTags.add(row.tag)
                                    }
                                }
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

    private suspend fun stopStream() {
        sessionGeneration++
        metadataJob?.cancelAndJoin(); metadataJob = null
        streamJob?.cancelAndJoin(); streamJob = null
    }

    fun setFilter(filter: LogFilter) = scope.launch {
        if (filter == state.value.filter && state.value.filterSettingsError == null) return@launch
        val editGeneration = ++filterEditGeneration
        mutableState.update { it.copy(filter = filter, queryError = null) }
        publish()
        // Accepted edits must finish in order, even when the window closes while
        // DataStore is writing. closeAndJoin drains them before storage is closed.
        withContext(NonCancellable) {
            filterSettingsWrites.withLock {
                try {
                    saveActiveFilter(filter)
                    if (editGeneration == filterEditGeneration) mutableState.update { it.copy(filterSettingsError = null) }
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    // Keep local filtering usable without claiming the write succeeded.
                    if (editGeneration == filterEditGeneration) mutableState.update {
                        it.copy(filterSettingsError = "Could not remember filters for next launch: ${e.message ?: "Please try again."}")
                    }
                }
            }
        }
    }

    fun togglePause() = scope.launch {
        val pause = !state.value.paused
        frozenRows = if (pause) buffer.snapshot() else null
        frozenAtMillis = if (pause) clock() else null
        mutableState.update { it.copy(paused = pause) }
        publish()
    }

    fun toggleFollow() = scope.launch { mutableState.update { it.copy(follow = !it.follow) } }

    fun setSoftWrap(enabled: Boolean) = scope.launch {
        try {
            saveSoftWrap(enabled)
            mutableState.update { it.copy(softWrap = enabled, viewSettingsError = null) }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            mutableState.update { it.copy(viewSettingsError = "Could not save wrapping preference: ${e.message ?: "Please try again."}") }
        }
    }

    fun setColumnVisible(column: LogColumn, visible: Boolean) = scope.launch {
        val next = if (visible) state.value.visibleColumns + column else state.value.visibleColumns - column
        try {
            saveVisibleColumns(next)
            mutableState.update { it.copy(visibleColumns = next, columnSettingsError = null) }
            publish()
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            mutableState.update { it.copy(columnSettingsError = "Could not save column settings: ${e.message ?: "Please try again."}") }
        }
    }

    fun setIncludeDateInTime(includeDate: Boolean) = scope.launch {
        try {
            saveIncludeDateInTime(includeDate)
            mutableState.update { it.copy(includeDateInTime = includeDate, columnSettingsError = null) }
            publish()
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            mutableState.update { it.copy(columnSettingsError = "Could not save column settings: ${e.message ?: "Please try again."}") }
        }
    }

    /** A local barrier: an in-flight pre-clear batch cannot repopulate the view. */
    fun clearView() = scope.launch {
        clearEpoch++
        buffer.clear()
        knownTags.clear()
        if (state.value.paused) frozenRows = emptyList()
        mutableState.update { it.copy(visible = emptyList(), softWrapForced = false) }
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
        frozenAtMillis = null
        deviceMetadata = DeviceMetadata()
        knownTags.clear()
        filterGeneration++
        pendingRender = false
        filterJob?.cancel()
        mutableState.update { it.copy(visible = emptyList(), retained = 0, evicted = 0, paused = false, softWrapForced = false, metadataWarning = null, availableTags = emptyList(), availablePackages = emptyList(), availableProcesses = emptyList()) }
    }

    private fun publish(captureChanged: Boolean = false) {
        mutableState.update { it.copy(retained = buffer.size, evicted = buffer.evicted, availableTags = knownTags.sorted()) }
        if (captureChanged && state.value.paused) return
        if (captureChanged && filterJob?.isActive == true) { pendingRender = true; return }
        val snapshot = frozenRows ?: buffer.snapshot()
        val filter = state.value.filter
        val context = FilterContext(frozenAtMillis ?: clock())
        val columns = LogColumn.entries.filter { it in state.value.visibleColumns }
        val includeDate = state.value.includeDateInTime
        val generation = ++filterGeneration
        pendingRender = false
        filterJob?.cancel()
        filterJob = scope.launch {
            try {
                val (filtered, forceWrap) = withContext(filterDispatcher) {
                    val result = if (!filter.active) snapshot else buildList {
                        snapshot.forEachIndexed { index, row ->
                            if (index % 128 == 0) ensureActive()
                            if (filter.matches(row, context)) add(row)
                        }
                    }
                    result to requiresSoftWrap(result, columns, includeDate)
                }
                ensureActive()
                mutableState.update { it.copy(visible = filtered, softWrapForced = forceWrap, queryError = filter.validation) }
            } catch (e: CancellationException) { throw e }
            catch (e: QueryEvaluationException) {
                mutableState.update { it.copy(visible = emptyList(), softWrapForced = false, queryError = e.message) }
            } finally {
                if (generation == filterGeneration) {
                    filterJob = null
                    if (pendingRender) { pendingRender = false; publish(captureChanged = true) }
                }
            }
        }
    }

    fun saveCurrentFilter() = scope.launch {
        val filter = state.value.filter
        val name = filter.compiled.name ?: return@launch
        if (filter.validation != null || state.value.queryError != null) return@launch
        withContext(NonCancellable) {
            filterSettingsWrites.withLock {
                try {
                    val next = state.value.savedFilters.filterNot { it.name == name } + SavedLogFilter(name, filter)
                    require(next.size <= 20) { "You can save 20 filters. Remove one before saving another." }
                    saveFilters(next)
                    mutableState.update { it.copy(savedFilters = next, error = null, notice = "Saved filter: $name") }
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { mutableState.update { it.copy(error = e.message ?: "Could not save this filter.") } }
            }
        }
    }

    fun deleteSavedFilter(name: String) = scope.launch {
        withContext(NonCancellable) {
            filterSettingsWrites.withLock {
                try {
                    val next = state.value.savedFilters.filterNot { it.name == name }
                    saveFilters(next)
                    mutableState.update { it.copy(savedFilters = next, error = null) }
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { mutableState.update { it.copy(error = e.message ?: "Could not remove this filter.") } }
            }
        }
    }

    fun dismissMessage() = scope.launch { mutableState.update { it.copy(error = null, notice = null) } }
    fun close() { scope.cancel() }
    suspend fun closeAndJoin() { close(); scope.coroutineContext.job.join() }
}
