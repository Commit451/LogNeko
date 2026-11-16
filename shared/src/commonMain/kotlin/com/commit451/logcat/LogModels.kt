package com.commit451.logcat

/** Android's log priorities, ordered from least to most severe. */
enum class LogLevel(val letter: String, val label: String, val priority: Int) {
    VERBOSE("V", "Verbose", 0), DEBUG("D", "Debug", 1), INFO("I", "Info", 2),
    WARN("W", "Warning", 3), ERROR("E", "Error", 4), FATAL("F", "Fatal", 5),
    UNKNOWN("?", "Other", -1);

    companion object {
        fun from(letter: String): LogLevel = if (letter == "A") FATAL else entries.firstOrNull { it.letter == letter } ?: UNKNOWN
    }
}

data class LogEntry(
    val id: Long,
    val timestamp: String,
    val pid: Int?,
    val tid: Int?,
    val level: LogLevel,
    val tag: String,
    val message: String,
) {
    fun asText(): String = "$timestamp ${pid ?: "-"} ${tid ?: "-"} ${level.letter} $tag: $message"
}

object LogParser {
    private val threadtime = Regex("""^(\d{2}-\d{2}\s+\d{2}:\d{2}:\d{2}\.\d+)\s+(\d+)\s+(\d+)\s+([VDIWEFA])\s+(.+?)\s*:\s?(.*)$""")

    fun parse(line: String, id: Long): LogEntry? {
        if (line.isBlank() || line.startsWith("--------- beginning of ") || line.startsWith("--------- switch to ")) return null
        val match = threadtime.matchEntire(line)
        if (match == null) return LogEntry(id, "", null, null, LogLevel.UNKNOWN, "logcat", line.take(16_384))
        val (time, pid, tid, level, tag, message) = match.destructured
        return LogEntry(id, time, pid.toIntOrNull(), tid.toIntOrNull(), LogLevel.from(level), tag.trim().take(512), message.take(16_384))
    }
}

data class LogFilter(
    val search: String = "",
    val tag: String = "",
    val pid: String = "",
    val minimum: LogLevel = LogLevel.VERBOSE,
) {
    val validation: String?
        get() = if (pid.isNotBlank() && (pid.toIntOrNull() == null || pid.toInt() < 0)) "PID must be a non-negative number." else null
    val active: Boolean get() = search.isNotBlank() || tag.isNotBlank() || pid.isNotBlank() || minimum != LogLevel.VERBOSE

    fun matches(entry: LogEntry): Boolean {
        if (validation != null) return false
        if (minimum != LogLevel.VERBOSE && entry.level.priority < minimum.priority) return false
        if (pid.isNotBlank() && entry.pid != pid.toIntOrNull()) return false
        if (tag.isNotBlank() && !entry.tag.contains(tag.trim(), ignoreCase = true)) return false
        return search.isBlank() || entry.asText().contains(search.trim(), ignoreCase = true)
    }
}

/** Bounds both row count and retained text; logs never become a database. */
class LogBuffer(private val maxEntries: Int = 50_000, private val maxCharacters: Int = 16 * 1024 * 1024) {
    private val rows = ArrayDeque<LogEntry>()
    private var characters = 0
    var evicted: Long = 0
        private set
    val size: Int get() = rows.size

    init { require(maxEntries > 0 && maxCharacters > 0) }

    fun add(entry: LogEntry) {
        rows.addLast(entry)
        characters += entry.message.length + entry.tag.length + entry.timestamp.length
        while (rows.size > maxEntries || characters > maxCharacters) {
            val removed = rows.removeFirst()
            characters -= removed.message.length + removed.tag.length + removed.timestamp.length
            evicted++
        }
    }
    fun snapshot(): List<LogEntry> = rows.toList()
    fun clear() { rows.clear(); characters = 0; evicted = 0 }
}

data class AdbDevice(val serial: String, val status: String, val model: String) {
    val online: Boolean get() = status == "device"
    val displayName: String get() = model.ifBlank { serial }.replace('_', ' ')
    val statusLabel: String get() = when (status) {
        "device" -> "Connected"
        "unauthorized" -> "Authorize USB debugging"
        "offline" -> "Offline"
        "no permissions" -> "USB permission required"
        else -> status
    }
}

object DeviceParser {
    fun parse(output: String): List<AdbDevice> = output.lineSequence().mapNotNull { line ->
        if (line.isBlank() || line.startsWith("List of devices") || line.startsWith("*")) return@mapNotNull null
        val pieces = line.trim().split(Regex("\\s+"))
        if (pieces.size < 2) return@mapNotNull null
        val status = if (pieces[1] == "no" && pieces.getOrNull(2) == "permissions") "no permissions" else pieces[1]
        if (status !in setOf("device", "offline", "unauthorized", "recovery", "sideload", "bootloader", "no permissions")) return@mapNotNull null
        AdbDevice(pieces[0], status, pieces.firstOrNull { it.startsWith("model:") }?.substringAfter(':').orEmpty())
    }.distinctBy { it.serial }.toList()
}
