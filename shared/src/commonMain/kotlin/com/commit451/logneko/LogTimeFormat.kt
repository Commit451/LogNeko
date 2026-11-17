package com.commit451.logneko

// Both the binary reader and threadtime parser produce MM-dd HH:mm:ss.fraction.
private val datedLogTimestamp = Regex("""\d{2}-\d{2}\s+(\d{2}:\d{2}:\d{2}(?:\.\d+)?)""")

/** Presentation only: retain the captured timestamp, precision, and timezone. */
internal fun formatLogTimestamp(timestamp: String, includeDate: Boolean): String {
    if (includeDate) return timestamp
    // Do not truncate unknown or already time-only values by blindly splitting on a space.
    return datedLogTimestamp.matchEntire(timestamp)?.groupValues?.get(1) ?: timestamp
}
