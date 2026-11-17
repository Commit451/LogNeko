package com.commit451.logneko

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.junit.Test
import kotlin.test.assertEquals

class LogBatchTimingTest {
    @Test(timeout = 10_000) fun aRowHandedToTheReceiverSurvivesTheBatchDeadlineBeforeResume() = runBlocking<Unit> {
        val rows = listOf(
            LogEntry(0, "time", 451, 452, LogLevel.INFO, "Synthetic", "before delayed resume"),
            LogEntry(1, "time", 451, 452, LogLevel.INFO, "Synthetic", "after delayed resume"),
        )
        val gateway = object : AdbGateway {
            override suspend fun resolve(override: String) = "/synthetic-fixture/adb"
            override suspend fun devices(adb: String) = listOf(AdbDevice("fixture", "device", "Synthetic fixture"))
            override fun lines(adb: String, serial: String) = emptyFlow<String>()
            override fun records(adb: String, serial: String) = flow {
                emit(rows[0])
                // Deliberately hold the controller's one worker after Channel.send
                // hands off the row but before its suspended receiver can resume.
                // The batch timer can fire independently in the meantime.
                Thread.sleep(500)
                emit(rows[1])
            }
            override suspend fun clear(adb: String, serial: String) = Unit
        }
        val app = LogcatController(gateway, dispatcher = Dispatchers.Default.limitedParallelism(1))
        try {
            app.configureAdb()
            withTimeout(5_000) { app.state.first { it.connection == Connection.DISCONNECTED } }
            withTimeout(5_000) { app.state.first { it.visible.size == it.retained } }
            assertEquals(rows.map { it.message }, app.state.value.visible.map { it.message }, "Batch deadlines must not discard a row already removed from the channel")
            assertEquals(rows.size, app.state.value.retained)
        } finally { app.close() }
    }
}
