package com.commit451.logneko

import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.UUID
import java.util.prefs.Preferences

internal fun withFilterFile(test: (File) -> Unit) {
    val directory = File(System.getenv("TMPDIR") ?: System.getProperty("java.io.tmpdir"), "logneko-filter-tests-${UUID.randomUUID()}")
    check(directory.mkdirs())
    try { test(directory.resolve("filters.preferences_pb")) }
    finally { directory.deleteRecursively() }
}

/** Blocking helpers are test-only; production bootstrap and writes are suspending. */
internal fun <T> withFilterStore(file: File, legacy: Preferences? = null, block: suspend (DataStoreFilterSettings) -> T): T = runBlocking {
    val owner = DesktopFilterStore(file, legacy)
    try { block(owner.settings) }
    finally { owner.close() }
}
