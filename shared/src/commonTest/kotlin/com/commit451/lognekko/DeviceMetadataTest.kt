package com.commit451.lognekko

import kotlin.test.*

class DeviceMetadataTest {
    private fun row(pid: Int = 123, uid: Int = 10123, time: Long = 20_000) =
        LogEntry(1, "time", pid, pid, LogLevel.INFO, "Test", "message", time, uid)

    @Test fun resolvesPackageAndRemoteProcessFromDeviceMetadata() {
        val metadata = DeviceMetadataParser.parse("package:com.example.app uid:10123\n", "PID UID ELAPSED NAME\n123 10123 00:10 com.example.app:worker\n", 20_000)
        val result = metadata.enrich(row())
        assertEquals("com.example.app", result.packageName); assertEquals("com.example.app:worker", result.processName)
    }
    @Test fun ambiguousSharedUidsAreNotAssignedToEveryPackage() {
        val metadata = DeviceMetadataParser.parse("package:android uid:1000\npackage:com.android.settings uid:1000", "12 1000 00:10 system_server", 20_000)
        val result = metadata.enrich(row(pid = 12, uid = 1000))
        assertNull(result.packageName); assertEquals("system_server", result.processName)
    }
    @Test fun knownProcessDisambiguatesSharedUid() {
        val metadata = DeviceMetadataParser.parse("package:android uid:1000\npackage:com.android.settings uid:1000", "12 1000 00:10 com.android.settings", 20_000)
        assertEquals("com.android.settings", metadata.enrich(row(pid = 12, uid = 1000)).packageName)
    }
    @Test fun uidCanIdentifyAShortLivedProcessPackage() {
        val metadata = DeviceMetadataParser.parse("package:com.example.app uid:10123", "", 20_000)
        assertEquals("com.example.app", metadata.enrich(row()).packageName)
        assertNull(metadata.enrich(row()).processName)
    }
    @Test fun reusedPidWithAnotherUidDoesNotMislabelTheProcess() {
        val metadata = DeviceMetadataParser.parse("package:com.example.new uid:10124\npackage:com.example.old uid:10123", "123 10124 00:10 com.example.new", 20_000)
        val result = metadata.enrich(row())
        assertNull(result.processName); assertEquals("com.example.old", result.packageName)
    }
    @Test fun historicalRowPredatingCurrentProcessKeepsProcessUnknown() {
        val metadata = DeviceMetadataParser.parse("package:com.example.app uid:10123", "123 10123 00:01 com.example.app:new", 20_000)
        assertNull(metadata.enrich(row(time = 10_000)).processName)
    }
    @Test fun resolvedRowsNeverChangeOwnerAfterPidReuse() {
        val original = row().copy(packageName = "com.old", processName = "old:worker")
        val metadata = DeviceMetadataParser.parse("package:com.new uid:10123", "123 10123 00:10 com.new", 20_000)
        assertEquals(original, metadata.enrich(original))
    }
    @Test fun workProfileAppIdsResolveWithoutInventingPackageNames() {
        val metadata = DeviceMetadataParser.parse("package:com.example.app uid:10123", "", 20_000)
        assertEquals("com.example.app", metadata.enrich(row(uid = 10 * 100_000 + 10123)).packageName)
    }
    @Test fun elapsedTimeParsesMinuteHourAndDayForms() {
        assertEquals((1 * 60 + 2) * 1000L, DeviceMetadataParser.elapsedMillis("01:02"))
        assertEquals((2 * 3600 + 3 * 60 + 4) * 1000L, DeviceMetadataParser.elapsedMillis("02:03:04"))
        assertEquals((1 * 86400 + 2 * 3600 + 3 * 60 + 4) * 1000L, DeviceMetadataParser.elapsedMillis("1-02:03:04"))
        assertNull(DeviceMetadataParser.elapsedMillis("unknown"))
    }
}
