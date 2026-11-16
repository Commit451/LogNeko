package com.commit451.lognekko

import java.io.EOFException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Decodes complete Android logger_entry records, preserving UID/time and multiline messages. */
internal class BinaryLogcatReader(private val input: InputStream) {
    fun read(): LogEntry? {
        val first = input.read()
        if (first < 0) return null
        val prefix = ByteArray(4)
        prefix[0] = first.toByte()
        readFully(prefix, 1, 3)
        val prefixBuffer = ByteBuffer.wrap(prefix).order(ByteOrder.LITTLE_ENDIAN)
        val payloadSize = prefixBuffer.short.toInt() and 0xffff
        val declaredHeaderSize = prefixBuffer.short.toInt() and 0xffff
        val headerSize = if (declaredHeaderSize == 0) 20 else declaredHeaderSize
        require(headerSize in 20..256 && payloadSize in 3..65_535) { "Invalid binary Logcat record header." }
        val headerBytes = ByteArray(headerSize)
        prefix.copyInto(headerBytes)
        readFully(headerBytes, 4, headerSize - 4)
        val header = ByteBuffer.wrap(headerBytes).order(ByteOrder.LITTLE_ENDIAN)
        val pid = header.getInt(4)
        val tid = header.getInt(8)
        val seconds = header.getInt(12).toLong() and 0xffffffffL
        val nanos = header.getInt(16).toLong() and 0xffffffffL
        require(nanos < 1_000_000_000L) { "Invalid binary Logcat timestamp." }
        val uid = if (headerSize >= 28) header.getInt(24).takeIf { it >= 0 } else null
        val payload = ByteArray(payloadSize)
        readFully(payload, 0, payloadSize)
        val tagEnd = (1 until payload.size).firstOrNull { payload[it] == 0.toByte() }
            ?: throw IllegalArgumentException("Logcat record has no tag terminator.")
        val messageEnd = if (payload.last() == 0.toByte()) payload.lastIndex else payload.size
        val priority = payload[0].toInt() and 0xff
        val level = LogLevel.entries.firstOrNull { it != LogLevel.UNKNOWN && it.priority + 2 == priority } ?: LogLevel.UNKNOWN
        val instant = Instant.ofEpochSecond(seconds, nanos)
        return LogEntry(
            id = 0, timestamp = formatter.format(instant), pid = pid, tid = tid, level = level,
            tag = payload.decodeToString(1, tagEnd).take(512),
            message = payload.decodeToString(tagEnd + 1, messageEnd.coerceAtLeast(tagEnd + 1)).take(16_384),
            timestampMillis = instant.toEpochMilli(), uid = uid,
        )
    }

    private fun readFully(destination: ByteArray, start: Int, length: Int) {
        var offset = start
        while (offset < start + length) {
            val count = input.read(destination, offset, start + length - offset)
            if (count < 0) throw EOFException("ADB ended in the middle of a Logcat record.")
            offset += count
        }
    }

    companion object {
        private val formatter = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss.SSS").withZone(ZoneId.systemDefault())
    }
}
