package dev.peekr.desktop.connection

/** One reading. Each value is null when the platform can't measure it (or it's the first sample). */
data class PerfSample(
    val time: Long,
    /** Percent of one CPU core, so a busy multi-threaded app can go above 100. */
    val cpuPercent: Double?,
    val memoryMb: Double?,
    /** Frames drawn since the previous sample. */
    val frames: Int?,
    /** Of [frames], how many missed their deadline (Android's "janky frames"). */
    val jankyFrames: Int?,
)

/** Samples one app's CPU, memory and frame stats from the outside. */
interface PerformanceSource {
    /** e.g. "PSS" (Android) or "RSS" (iOS Simulator). */
    val memoryLabel: String
    val supportsFrames: Boolean
    val intervalMs: Long

    /** Null when the app isn't running. Blocking; call off the UI thread. */
    fun sample(): PerfSample?
}

/**
 * Android, over adb: CPU from /proc/<pid>/stat, memory (PSS) from dumpsys meminfo and
 * frames from dumpsys gfxinfo (reset after each read, so every sample covers one interval).
 * Works for any app, with or without the SDK.
 */
class AdbPerformance(private val adb: Adb, private val serial: String, private val pkg: String) : PerformanceSource {
    override val memoryLabel = "PSS"
    override val supportsFrames = true
    override val intervalMs = 2_000L

    private var lastPid: Int? = null
    private var lastTicks: Long? = null
    private var lastAtNs: Long = 0

    override fun sample(): PerfSample? {
        // One round trip: pid, then CPU ticks, memory and frames, split on a marker line.
        val out = adb.shell(
            serial,
            "P=\$(pidof $pkg); echo \$P; echo $MARKER; [ -n \"\$P\" ] && cat /proc/\${P%% *}/stat; echo $MARKER; " +
                "[ -n \"\$P\" ] && dumpsys meminfo \${P%% *} | grep -E 'TOTAL'; echo $MARKER; " +
                "[ -n \"\$P\" ] && dumpsys gfxinfo $pkg reset | grep -E 'Total frames rendered|Janky frames:'",
        )
        val now = System.nanoTime()
        val parts = out.split(MARKER)
        val pid = parts.getOrNull(0)?.trim()?.split(Regex("\\s+"))?.firstOrNull()?.toIntOrNull()
        if (pid == null) {
            lastPid = null
            return null
        }
        val newProcess = pid != lastPid

        val ticks = parseCpuTicks(parts.getOrNull(1).orEmpty())
        val cpu = if (!newProcess && ticks != null && lastTicks != null && now > lastAtNs) {
            val seconds = (now - lastAtNs) / 1e9
            ((ticks - lastTicks!!) / CLOCK_TICKS / seconds * 100).coerceAtLeast(0.0)
        } else {
            null
        }
        lastPid = pid
        lastTicks = ticks
        lastAtNs = now

        val (frames, janky) = parseFrames(parts.getOrNull(3).orEmpty())
        return PerfSample(
            time = System.currentTimeMillis(),
            cpuPercent = cpu,
            memoryMb = parsePssKb(parts.getOrNull(2).orEmpty())?.let { it / 1024.0 },
            // The first read after (re)start covers everything since launch, not one interval.
            frames = frames.takeUnless { newProcess },
            jankyFrames = janky.takeUnless { newProcess },
        )
    }

    companion object {
        private const val MARKER = "@@PEEKR@@"
        /** USER_HZ; 100 on every Android device. */
        private const val CLOCK_TICKS = 100.0

        /** utime + stime from /proc/<pid>/stat. The name field can contain spaces, so count from its closing ')'. */
        fun parseCpuTicks(stat: String): Long? {
            val fields = stat.substringAfterLast(')', "").trim().split(Regex("\\s+"))
            val utime = fields.getOrNull(11)?.toLongOrNull() ?: return null
            val stime = fields.getOrNull(12)?.toLongOrNull() ?: return null
            return utime + stime
        }

        /** "TOTAL PSS: 49313 ..." (Android 10+) or the older "TOTAL 49313 ..." row, in KB. */
        fun parsePssKb(meminfo: String): Long? =
            (Regex("""TOTAL PSS:\s+(\d+)""").find(meminfo) ?: Regex("""(?m)^\s*TOTAL\s+(\d+)""").find(meminfo))
                ?.groupValues?.get(1)?.toLongOrNull()

        fun parseFrames(gfxinfo: String): Pair<Int?, Int?> =
            Regex("""Total frames rendered:\s+(\d+)""").find(gfxinfo)?.groupValues?.get(1)?.toIntOrNull() to
                Regex("""Janky frames:\s+(\d+)""").find(gfxinfo)?.groupValues?.get(1)?.toIntOrNull()
    }
}

/**
 * iOS Simulator apps are ordinary Mac processes, so `ps` reports their CPU and resident memory.
 * Frame timing isn't available from outside the app.
 */
class SimulatorPerformance(private val udid: String, private val executable: String) : PerformanceSource {
    override val memoryLabel = "RSS"
    override val supportsFrames = false
    override val intervalMs = 1_000L

    override fun sample(): PerfSample? {
        val line = runCommand(listOf("ps", "-Ax", "-o", "pid=,%cpu=,rss=,command="), timeoutSeconds = 10)
            .lineSequence()
            .firstOrNull { it.contains("/$udid/") && it.substringBefore(" -").trimEnd().endsWith(".app/$executable") }
            ?: return null
        val cols = line.trim().split(Regex("\\s+"), limit = 4)
        return PerfSample(
            time = System.currentTimeMillis(),
            cpuPercent = cols.getOrNull(1)?.toDoubleOrNull(),
            memoryMb = cols.getOrNull(2)?.toLongOrNull()?.let { it / 1024.0 },
            frames = null,
            jankyFrames = null,
        )
    }
}
