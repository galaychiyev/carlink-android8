package com.carlink.logging

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/** Category shown in the in-app log viewer. Derived from the log tag and message prefix. */
enum class LogCategory {
    CONNECTION,
    VIDEO,
    AUDIO,
    NAVIGATION,
    APP,
    ;

    companion object {
        private val CONNECTION_TAGS =
            setOf("USB", "ADAPTR", "PHONE", "CONFIG", "COMMAND", "SERIALIZE", "ERROR_RECOVERY", "PROTO_UNKNOWN", "USB_RAW")
        private val CONNECTION_PREFIXES =
            listOf(
                "RECONNECT", "USB", "PLUGGED", "DEVICE", "PHASE", "STATUS", "SESSION", "ESCALATION",
                "WIFI", "CMD", "HEARTBEAT", "STATE", "ADAPTER", "PHONE", "BT", "BOX", "CONNECT",
            )

        fun of(
            tag: String?,
            message: String,
        ): LogCategory {
            val t = tag?.uppercase().orEmpty()
            when {
                t in CONNECTION_TAGS -> return CONNECTION
                t.startsWith("VIDEO") || t.startsWith("H264") -> return VIDEO
                t.startsWith("AUDIO") || t == "MIC" || t.startsWith("MEDIA") || t.startsWith("CARLINK_") -> return AUDIO
                t == "NAVI" || t == "CLUSTER" || t == "ICON_SHIM" -> return NAVIGATION
            }
            // Untagged or generic tags (MAIN, UI, ...): look at the "[PREFIX]" of the message.
            if (message.startsWith("[")) {
                val prefix = message.substring(1, message.indexOf(']').takeIf { it > 0 } ?: 1).uppercase()
                when {
                    CONNECTION_PREFIXES.any { prefix.startsWith(it) } -> return CONNECTION
                    prefix.startsWith("VIDEO") || prefix.startsWith("DECODER") || prefix.startsWith("KEYFRAME") ||
                        prefix.startsWith("FRAME") || prefix.startsWith("COMPOSER") -> return VIDEO
                    prefix.startsWith("AUDIO") || prefix.startsWith("MIC") || prefix.startsWith("MEDIA") -> return AUDIO
                    prefix.startsWith("NAVI") || prefix.startsWith("CLUSTER") || prefix.startsWith("GPS") -> return NAVIGATION
                }
            }
            return APP
        }
    }
}

data class LogEntry(
    val id: Long,
    val timestamp: Long,
    val level: Logger.Level,
    val tag: String?,
    val message: String,
    /** Pre-formatted time from a log file line (null for live entries). */
    val timeText: String? = null,
) {
    val category: LogCategory = LogCategory.of(tag, message)
}

/**
 * In-memory ring buffer for the in-app log viewer. Fed directly by [Logger.log] with every
 * INFO+ entry (and DEBUG when the active preset allows it), independent of file logging.
 */
object LogBuffer {
    const val CAPACITY = 5000

    private val entries = ArrayDeque<LogEntry>(CAPACITY)
    private var nextId = 0L
    private val _version = MutableStateFlow(0L)

    /** Bumped on every change; the viewer re-reads [snapshot] when it changes. */
    val version: StateFlow<Long> = _version.asStateFlow()

    fun add(
        level: Logger.Level,
        tag: String?,
        message: String,
        timestamp: Long,
    ) {
        synchronized(entries) {
            if (entries.size >= CAPACITY) entries.removeFirst()
            entries.addLast(LogEntry(nextId++, timestamp, level, tag, message))
            _version.value = nextId
        }
    }

    fun snapshot(): List<LogEntry> = synchronized(entries) { entries.toList() }

    /**
     * Writes the in-memory entries to [file] in the same line format as the saved log files,
     * so "Export all" works even when "Save logs to file" is off. Returns false when empty.
     */
    fun writeTo(file: java.io.File): Boolean {
        val list = snapshot()
        if (list.isEmpty()) return false
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS", java.util.Locale.US)
        file.bufferedWriter().use { w ->
            for (e in list) {
                w.append(fmt.format(java.util.Date(e.timestamp)))
                    .append(' ')
                    .append(e.level.name.first())
                    .append(' ')
                if (e.tag != null) w.append('[').append(e.tag).append("] ")
                w.append(e.message).append('\n')
            }
        }
        return true
    }

    fun clear() {
        synchronized(entries) {
            entries.clear()
            _version.value = ++nextId
        }
    }

    // File line format (FileLogManager): "<time> <L> [TAG] message"
    private val FILE_LINE = Regex("""^(\S+) ([VDIWE]) (?:\[([^\]]+)\] )?(.*)$""")

    /** Parses a saved log file into entries (last [maxLines] lines). Unparsable lines join the previous entry. */
    fun parseFile(
        file: File,
        maxLines: Int = 20000,
    ): List<LogEntry> {
        val lines = ArrayDeque<String>(maxLines)
        file.useLines { seq ->
            seq.forEach {
                if (lines.size >= maxLines) lines.removeFirst()
                lines.addLast(it)
            }
        }
        val result = ArrayList<LogEntry>(lines.size)
        var id = 0L
        for (line in lines) {
            val m = FILE_LINE.matchEntire(line)
            if (m != null) {
                val level =
                    when (m.groupValues[2]) {
                        "E" -> Logger.Level.ERROR
                        "W" -> Logger.Level.WARN
                        "I" -> Logger.Level.INFO
                        "D" -> Logger.Level.DEBUG
                        else -> Logger.Level.VERBOSE
                    }
                result.add(
                    LogEntry(
                        id = id++,
                        timestamp = 0L,
                        level = level,
                        tag = m.groupValues[3].ifEmpty { null },
                        message = m.groupValues[4],
                        timeText = m.groupValues[1].substringAfter('T'),
                    ),
                )
            } else if (line.isNotBlank()) {
                val last = result.lastOrNull()
                if (last != null && last.timeText != null) {
                    result[result.lastIndex] = last.copy(message = last.message + "\n" + line)
                } else {
                    result.add(LogEntry(id++, 0L, Logger.Level.INFO, null, line, timeText = ""))
                }
            }
        }
        return result
    }
}
