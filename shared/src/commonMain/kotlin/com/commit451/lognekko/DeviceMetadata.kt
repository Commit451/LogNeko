package com.commit451.lognekko

/** Identity is captured per row; resolved rows are never reassigned after PID reuse. */
data class ProcessIdentity(val pid: Int, val uid: Int, val name: String, val startedAtMillis: Long?)

data class DeviceMetadata(
    val processes: Map<Int, ProcessIdentity> = emptyMap(),
    val packagesByAppId: Map<Int, Set<String>> = emptyMap(),
    val installedPackages: Set<String> = emptySet(),
    val observedAtMillis: Long? = null,
) {
    fun enrich(entry: LogEntry): LogEntry {
        if (entry.processName != null && entry.packageName != null) return entry
        val candidate = processes[entry.pid]
        val process = candidate?.takeIf {
            (entry.uid == null || it.uid == entry.uid) &&
                (entry.timestampMillis == null || it.startedAtMillis == null || entry.timestampMillis >= it.startedAtMillis)
        }
        val processName = entry.processName ?: process?.name
        val processPackage = processName?.substringBefore(':')?.takeIf { it in installedPackages }
        val uid = entry.uid ?: process?.uid
        // Never assign every shared-UID package to a row. Ambiguous identities stay unknown.
        val recent = entry.timestampMillis == null || observedAtMillis == null || entry.timestampMillis >= observedAtMillis - 3_000L
        val uidPackage = if (process != null || (entry.processName == null && recent)) uid?.let { packagesByAppId[it % 100_000]?.singleOrNull() } else null
        val packageName = entry.packageName ?: processPackage ?: uidPackage
        return if (packageName == entry.packageName && processName == entry.processName) entry else entry.copy(packageName = packageName, processName = processName)
    }
}

object DeviceMetadataParser {
    private val packageRow = Regex("^package:([^\\s]+)\\s+uid:(\\d+).*$")
    private val processRow = Regex("^\\s*(\\d+)\\s+(\\d+)\\s+([^\\s]+)\\s+(.+?)\\s*$")

    fun parse(packages: String, processes: String, deviceNowMillis: Long): DeviceMetadata {
        val byUid = mutableMapOf<Int, MutableSet<String>>()
        packages.lineSequence().forEach { line ->
            val match = packageRow.matchEntire(line.trim()) ?: return@forEach
            val uid = match.groupValues[2].toIntOrNull() ?: return@forEach
            byUid.getOrPut(uid % 100_000) { mutableSetOf() }.add(match.groupValues[1])
        }
        val processMap = processes.lineSequence().mapNotNull { line ->
            val match = processRow.matchEntire(line) ?: return@mapNotNull null
            val pid = match.groupValues[1].toIntOrNull() ?: return@mapNotNull null
            val uid = match.groupValues[2].toIntOrNull() ?: return@mapNotNull null
            val elapsed = elapsedMillis(match.groupValues[3])
            // ETIME is rounded to seconds. Use a conservative start boundary.
            val started = elapsed?.let { deviceNowMillis - it + 1_000L }
            ProcessIdentity(pid, uid, match.groupValues[4], started)
        }.associateBy { it.pid }
        return DeviceMetadata(processMap, byUid.mapValues { it.value.toSet() }, byUid.values.flatten().toSet(), deviceNowMillis)
    }

    internal fun elapsedMillis(text: String): Long? {
        val days = if ('-' in text) text.substringBefore('-').toLongOrNull() ?: return null else 0L
        val fields = text.substringAfter('-').split(':').map { it.toLongOrNull() ?: return null }
        if (fields.size !in 2..3 || fields.any { it < 0 } || days < 0) return null
        val seconds = if (fields.size == 3) fields[0] * 3600L + fields[1] * 60L + fields[2] else fields[0] * 60L + fields[1]
        return (days * 86400L + seconds) * 1000L
    }
}
