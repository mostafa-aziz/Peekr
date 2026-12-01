package dev.peekr.protocol

/** Parses `logcat -v threadtime` lines; shared by the SDK (on device) and the desktop (adb-only mode). */
object Logcat {
    // "12-01 10:15:30.123  1234  1250 D MyTag   : message"
    private val THREADTIME = Regex("""^(\d\d-\d\d \d\d:\d\d:\d\d\.\d+)\s+(\d+)\s+(\d+)\s+([VDIWEFA])\s+(.*?)\s*: (.*)$""")

    fun parseThreadtime(line: String): LogEntry? {
        val m = THREADTIME.find(line) ?: return null
        val (time, pid, tid, level, tag, message) = m.destructured
        return LogEntry(
            time = time,
            level = when (level) {
                "V" -> LogLevel.VERBOSE
                "D" -> LogLevel.DEBUG
                "I" -> LogLevel.INFO
                "W" -> LogLevel.WARN
                "E" -> LogLevel.ERROR
                else -> LogLevel.ASSERT
            },
            tag = tag,
            message = message,
            pid = pid.toInt(),
            tid = tid.toInt(),
        )
    }
}
