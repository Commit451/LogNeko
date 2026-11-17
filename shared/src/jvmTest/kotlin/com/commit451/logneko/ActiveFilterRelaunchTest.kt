package com.commit451.logneko

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.Test
import java.io.File
import java.net.URLClassLoader
import java.util.concurrent.TimeUnit
import kotlin.test.*

class ActiveFilterRelaunchTest {
    @Test fun filtersSurviveSeparateJvmLaunchesWithoutShutdownHooks() = withFilterFile { file ->
        val java = File(System.getProperty("java.home"), "bin/" + if (System.getProperty("os.name").startsWith("Windows")) "java.exe" else "java")
        // Gradle's worker classpath may contain only its bootstrap JAR.
        val classpath = (System.getProperty("java.class.path").split(File.pathSeparator) +
            generateSequence(javaClass.classLoader) { it.parent }.filterIsInstance<URLClassLoader>()
                .flatMap { it.urLs.asSequence() }.map { File(it.toURI()).path }.toList())
            .distinct().joinToString(File.pathSeparator)
        for (stage in listOf("write", "restore-and-reset", "restore-empty")) {
            val process = ProcessBuilder(java.absolutePath, "-cp", classpath,
                ActiveFilterProcessFixture::class.java.name, file.absolutePath, stage)
                .redirectErrorStream(true).start()
            try {
                assertTrue(process.waitFor(30, TimeUnit.SECONDS), "Child JVM timed out: $stage")
                val output = process.inputStream.bufferedReader().readText()
                assertEquals(0, process.exitValue(), "$stage: $output")
                assertContains(output, "$stage: OK")
                assertTrue(file.isFile && file.length() > 0, "Must persist a real DataStore file")
            } finally { if (process.isAlive) process.destroyForcibly().waitFor(5, TimeUnit.SECONDS) }
        }
    }
}

/** Test-only separate-process driver; never touches the real app's settings. */
object ActiveFilterProcessFixture {
    @JvmStatic fun main(args: Array<String>) {
        require(args.size == 2)
        val file = File(args[0])
        require(file.name == "filters.preferences_pb" && file.parentFile.name.startsWith("logneko-filter-tests-"))
        val owner = DesktopFilterStore(file)
        val settings = owner.settings
        val expected = LogFilter("package=:com.example.app tag:Network pid:451 level:WARN age:30s", LogLevel.WARN, true)
        val preset = SavedLogFilter("Recent", expected.copy(search = "name:Recent ${expected.search}"))
        val gateway = object : AdbGateway {
            override suspend fun resolve(override: String) = error("This fixture must not start ADB")
            override suspend fun devices(adb: String) = emptyList<AdbDevice>()
            override fun lines(adb: String, serial: String) = emptyFlow<String>()
            override suspend fun clear(adb: String, serial: String) = Unit
        }
        runBlocking {
            val app = LogcatController(gateway, Dispatchers.Unconfined, Dispatchers.Unconfined,
                initialFilter = settings.activeFilter(), saveActiveFilter = settings::saveActiveFilter,
                initialSavedFilters = settings.savedFilters(), saveFilters = settings::saveFilters)
            when (args[1]) {
                "write" -> {
                    check(app.state.value.filter == LogFilter())
                    app.setFilter(expected).join()
                    check(app.state.value.filterSettingsError == null)
                    check(settings.activeFilter() == expected)
                    settings.saveFilters(listOf(preset))
                }
                "restore-and-reset" -> {
                    check(app.state.value.filter == expected)
                    check(app.state.value.savedFilters == listOf(preset))
                    val now = 1_000_000L
                    val fresh = LogEntry(0, "time", 451, 452, LogLevel.ERROR, "Network", "Synthetic",
                        timestampMillis = now - 1_000, packageName = "com.example.app")
                    check(app.state.value.filter.matches(fresh, FilterContext(now)))
                    check(!app.state.value.filter.matches(fresh.copy(packageName = "com.other.app"), FilterContext(now)))
                    check(!app.state.value.filter.matches(fresh.copy(timestampMillis = now - 30_001), FilterContext(now)))
                    app.setFilter(LogFilter()).join()
                    check(app.state.value.filterSettingsError == null)
                }
                "restore-empty" -> {
                    check(app.state.value.filter == LogFilter())
                    check(app.state.value.savedFilters == listOf(preset))
                }
                else -> error("Unknown fixture stage")
            }
            app.closeAndJoin()
        }
        println("${args[1]}: OK")
        System.out.flush()
        // Bypass all shutdown hooks and DataStore.close: each edit has already
        // committed to disk, not only an in-memory Preferences object.
        Runtime.getRuntime().halt(0)
    }
}
