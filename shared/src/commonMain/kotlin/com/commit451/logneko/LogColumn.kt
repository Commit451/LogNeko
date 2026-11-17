package com.commit451.logneko

/** Stable preference keys; hiding a column never removes its captured data. */
enum class LogColumn(val key: String, val label: String, val visibleByDefault: Boolean = true) {
    TIME("time", "Time"),
    LEVEL("level", "Level"),
    PID_TID("pidTid", "PID / TID", visibleByDefault = false),
    TAG("tag", "Tag"),
    PACKAGE("package", "Package"),
    MESSAGE("message", "Message");

    companion object {
        val defaults: Set<LogColumn> get() = entries.filter { it.visibleByDefault }.toSet()
    }
}
