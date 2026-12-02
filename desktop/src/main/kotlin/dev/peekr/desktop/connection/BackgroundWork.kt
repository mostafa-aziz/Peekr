package dev.peekr.desktop.connection

import dev.peekr.protocol.Methods
import dev.peekr.protocol.PeekrProtocol
import dev.peekr.protocol.Plugins
import dev.peekr.protocol.WorkCancel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import java.sql.DriverManager

/** A job the system scheduled for the app (`dumpsys jobscheduler`). */
data class SystemJob(
    val namespace: String?,
    val id: Int,
    val service: String,
    /** Explicit constraints, e.g. "Network", "Charging", "Delay". */
    val required: List<String>,
    /** What it's still waiting for, including system reasons such as Doze or quota. */
    val waitingFor: List<String>,
    val ready: Boolean,
    /** Relative to now, e.g. "in 59m 52s"; null when it can run straight away. */
    val earliest: String?,
    val periodic: String?,
)

/** A WorkManager request, from the app's WorkManager database. */
data class WorkSpecInfo(
    val id: String,
    val workerClass: String,
    val state: State,
    val uniqueNames: List<String>,
    val tags: List<String>,
    val intervalMs: Long,
    val initialDelayMs: Long,
    val runAttempts: Int,
    val constraints: List<String>,
    val systemJobId: Int?,
) {
    enum class State(val label: String, val finished: Boolean = false) {
        ENQUEUED("Enqueued"), RUNNING("Running"), SUCCEEDED("Succeeded", true), FAILED("Failed", true),
        BLOCKED("Blocked"), CANCELLED("Cancelled", true),
    }
}

/** One row of the Background work screen: WorkManager work (with its system job) or a plain JobScheduler job. */
data class BackgroundTask(val work: WorkSpecInfo?, val job: SystemJob?) {
    val key = work?.id ?: "job:${job?.namespace}:${job?.id}"
    val name: String = work?.workerClass?.substringAfterLast('.') ?: job?.service?.substringAfterLast('.').orEmpty()
    val fullName: String = work?.workerClass ?: job?.service.orEmpty()
    val isWorkManager get() = work != null
    val finished get() = work?.state?.finished == true
    val state: String = when {
        work != null -> work.state.label
        job?.ready == true -> "Ready"
        else -> "Waiting"
    }
    val constraints: List<String> = work?.constraints ?: job?.required.orEmpty()
    val schedule: String? = when {
        work != null && work.intervalMs > 0 -> "every ${formatDuration(work.intervalMs)}"
        job?.periodic != null -> job.periodic
        else -> null
    }
    /** Run now needs a job in JobScheduler to trigger. */
    val canRun get() = job != null && !finished
}

/**
 * Background work of an Android app, read and driven over adb:
 * - JobScheduler jobs from `dumpsys jobscheduler <package>`; "Run now" is `cmd jobscheduler run -f`.
 * - WorkManager requests from the app's WorkManager database (copied with run-as), matched to
 *   their JobScheduler jobs. Cancelling WorkManager work goes through the SDK ([connection]),
 *   because cancelling only the system job would be undone on the app's next launch.
 */
class AndroidBackgroundWork(
    private val adb: Adb,
    private val serial: String,
    private val packageName: String,
    private val connection: AppConnection?,
) {
    val canCancelWork get() = connection != null

    private val workDir: File by lazy { Files.createTempDirectory("peekr-work").toFile().apply { deleteOnExit() } }

    suspend fun load(): List<BackgroundTask> = withContext(Dispatchers.IO) {
        val jobs = parseJobs(adb.shell(serial, "dumpsys jobscheduler $packageName"), packageName)
        val work = runCatching { readWorkDatabase() }.getOrDefault(emptyList())
        val byId = jobs.associateBy { it.id }
        val claimed = mutableSetOf<Int>()
        val tasks = work.map { spec ->
            // WorkManager's jobs run in its SystemJobService; match them by the id WorkManager recorded.
            val job = spec.systemJobId?.let { id -> byId[id]?.takeIf { it.service.endsWith(WORK_MANAGER_SERVICE) } }
            job?.let { claimed += it.id }
            BackgroundTask(spec, job)
        }
        val others = jobs.filter { it.id !in claimed }.map { BackgroundTask(null, it) }
        // Pending work first, newest-looking last; finished WorkManager entries at the end.
        (tasks + others).sortedWith(compareBy<BackgroundTask> { it.finished }.thenBy { it.name })
    }

    fun runNow(task: BackgroundTask) {
        val job = requireNotNull(task.job) { "This work isn't scheduled with JobScheduler, so it can't be started from here" }
        val out = adb.shell(serial, "cmd jobscheduler run -f ${namespaceArg(job)}$packageName ${job.id}")
        check("Running job" in out) { out.trim().ifEmpty { "JobScheduler didn't start the job" } }
    }

    suspend fun cancel(task: BackgroundTask) {
        val work = task.work
        if (work != null) {
            val conn = connection ?: error("Cancelling WorkManager work needs the Peekr SDK in the app")
            conn.request(Plugins.WORK, Methods.WORK_CANCEL, PeekrProtocol.toPayload(WorkCancel(work.id)))
            return
        }
        val job = requireNotNull(task.job)
        withContext(Dispatchers.IO) {
            val out = adb.shell(serial, "cmd jobscheduler cancel ${namespaceArg(job)}$packageName ${job.id}")
            check(out.isBlank() || "cancel" in out.lowercase()) { out.trim() }
        }
    }

    private fun namespaceArg(job: SystemJob) = job.namespace?.let { "-n $it " }.orEmpty()

    /** Copies WorkManager's database out of the app (no_backup on current versions, databases on old ones). */
    private fun readWorkDatabase(): List<WorkSpecInfo> {
        val folder = listOf("no_backup", "databases").firstOrNull { dir ->
            adb.shell(serial, "run-as $packageName ls $dir").lines().any { it.trim() == WORK_DB }
        } ?: return emptyList()
        val listing = adb.shell(serial, "run-as $packageName ls $folder").lines().map { it.trim() }.toSet()
        listOf(WORK_DB, "$WORK_DB-wal", "$WORK_DB-shm").forEach { name ->
            val local = File(workDir, name).apply { delete() }
            if (name in listing) adb.execOutToFile(serial, "run-as $packageName cat $folder/$name", local)
        }
        return DriverManager.getConnection("jdbc:sqlite:${File(workDir, WORK_DB).absolutePath}").use { conn ->
            fun multi(table: String): Map<String, List<String>> = runCatching {
                conn.createStatement().use { st ->
                    st.executeQuery("SELECT work_spec_id, ${if (table == "WorkTag") "tag" else "name"} FROM $table").use { rs ->
                        buildList { while (rs.next()) add(rs.getString(1) to rs.getString(2)) }
                    }
                }.groupBy({ it.first }, { it.second })
            }.getOrDefault(emptyMap())
            val tags = multi("WorkTag")
            val names = multi("WorkName")
            // The newest generation's system job id (generations exist since WorkManager 2.8).
            val systemIds = conn.createStatement().use { st ->
                st.executeQuery("SELECT * FROM SystemIdInfo").use { rs ->
                    val cols = (1..rs.metaData.columnCount).map { rs.metaData.getColumnName(it) }
                    buildList {
                        while (rs.next()) {
                            val gen = if ("generation" in cols) rs.getInt("generation") else 0
                            add(Triple(rs.getString("work_spec_id"), gen, rs.getInt("system_id")))
                        }
                    }
                }
            }.groupBy { it.first }.mapValues { (_, v) -> v.maxBy { it.second }.third }

            conn.createStatement().use { st ->
                st.executeQuery("SELECT * FROM WorkSpec").use { rs ->
                    buildList {
                        while (rs.next()) {
                            val id = rs.getString("id")
                            val worker = rs.getString("worker_class_name")
                            add(
                                WorkSpecInfo(
                                    id = id,
                                    workerClass = worker,
                                    state = WorkSpecInfo.State.entries.getOrElse(rs.getInt("state")) { WorkSpecInfo.State.ENQUEUED },
                                    uniqueNames = names[id].orEmpty(),
                                    // WorkManager tags every request with its worker class; that's not news.
                                    tags = tags[id].orEmpty().filter { it != worker },
                                    intervalMs = rs.getLong("interval_duration"),
                                    initialDelayMs = rs.getLong("initial_delay"),
                                    runAttempts = rs.getInt("run_attempt_count"),
                                    constraints = buildList {
                                        when (rs.getInt("required_network_type")) {
                                            1 -> add("Network")
                                            2 -> add("Unmetered network")
                                            3 -> add("Not roaming")
                                            4 -> add("Metered network")
                                            5 -> add("Temporarily unmetered")
                                        }
                                        if (rs.getInt("requires_charging") != 0) add("Charging")
                                        if (rs.getInt("requires_device_idle") != 0) add("Device idle")
                                        if (rs.getInt("requires_battery_not_low") != 0) add("Battery not low")
                                        if (rs.getInt("requires_storage_not_low") != 0) add("Storage not low")
                                    },
                                    systemJobId = systemIds[id],
                                ),
                            )
                        }
                    }
                }
            }
        }
    }

    companion object {
        const val WORK_DB = "androidx.work.workdb"
        const val WORK_MANAGER_SERVICE = "androidx.work.impl.background.systemjob.SystemJobService"

        private val JOB_HEADER = Regex("""^\s{2}JOB (?:#|(\S+?):)(\S+?)/(-?\d+): \S+ .*$""")

        /** Parses the "Registered jobs" section of `dumpsys jobscheduler`, keeping [packageName]'s jobs. */
        fun parseJobs(dump: String, packageName: String): List<SystemJob> {
            val lines = dump.lines()
            val start = lines.indexOfFirst { it.startsWith("Registered ") && it.trimEnd().endsWith("jobs:") }
            if (start < 0) return emptyList()
            val jobs = mutableListOf<SystemJob>()
            var i = start + 1
            while (i < lines.size) {
                val line = lines[i]
                if (line.isNotBlank() && !line.startsWith("  ")) break // next top-level section
                val header = JOB_HEADER.matchEntire(line)
                if (header == null) { i++; continue }
                val body = mutableListOf<String>()
                i++
                while (i < lines.size && lines[i].startsWith("    ")) body += lines[i++].trim()
                fun field(prefix: String) = body.firstOrNull { it.startsWith(prefix) }?.removePrefix(prefix)?.trim()
                val service = field("Service:") ?: continue
                if (!service.startsWith("$packageName/")) continue
                val earliest = field("Run time:")?.let { Regex("""earliest=([^,]+)""").find(it)?.groupValues?.get(1) }
                jobs += SystemJob(
                    namespace = header.groupValues[1].ifEmpty { null },
                    id = header.groupValues[3].toInt(),
                    service = service.substringAfter('/').let { if (it.startsWith(".")) packageName + it else it },
                    required = constraintNames(field("Required constraints:")).filter { it in EXPLICIT },
                    waitingFor = constraintNames(field("Unsatisfied constraints:")),
                    ready = field("Ready:")?.startsWith("true") == true,
                    earliest = earliest?.takeIf { it.startsWith("+") }?.let { "in " + formatDumpDuration(it.removePrefix("+")) },
                    periodic = field("PERIODIC:")?.let { p ->
                        Regex("""interval=\+?([^\s]+)""").find(p)?.groupValues?.get(1)?.let { "every " + formatDumpDuration(it) }
                    },
                )
            }
            return jobs
        }

        private val CONSTRAINT_LABELS = mapOf(
            "CHARGING" to "Charging",
            "BATTERY_NOT_LOW" to "Battery not low",
            "STORAGE_NOT_LOW" to "Storage not low",
            "IDLE" to "Device idle",
            "CONNECTIVITY" to "Network",
            "TIMING_DELAY" to "Delay",
            "DEADLINE" to "Deadline",
            "CONTENT_TRIGGER" to "Content change",
            "DEVICE_NOT_DOZING" to "Doze to end",
            "BACKGROUND_NOT_RESTRICTED" to "Background restriction lifted",
            "WITHIN_QUOTA" to "Quota",
            "WITHIN_EXPEDITED_QUOTA" to "Expedited quota",
            "PREFETCH" to "Prefetch window",
        )
        private val EXPLICIT = setOf("Charging", "Battery not low", "Storage not low", "Device idle", "Network", "Delay", "Deadline", "Content change")

        /** "TIMING_DELAY CONNECTIVITY FLEXIBILITY [0x90200000]" -> ["Delay", "Network"]; unknown flags are dropped. */
        private fun constraintNames(field: String?): List<String> =
            field.orEmpty().substringBefore('[').split(' ').mapNotNull { CONSTRAINT_LABELS[it.trim()] }

        /** "59m52s780ms" -> "59m 52s"; "1d2h0m0s0ms" -> "1d 2h". */
        internal fun formatDumpDuration(text: String): String {
            val parts = Regex("""(\d+)(d|h|ms|m|s)""").findAll(text).map { it.groupValues[1].toLong() to it.groupValues[2] }
                .filter { it.second != "ms" && it.first > 0 }.toList()
            return parts.take(2).joinToString(" ") { "${it.first}${it.second}" }.ifEmpty { "a moment" }
        }
    }
}

/** 3_600_000 -> "1h", 5_400_000 -> "1h 30m", 900_000 -> "15m". */
internal fun formatDuration(ms: Long): String {
    val d = ms / 86_400_000; val h = ms / 3_600_000 % 24; val m = ms / 60_000 % 60; val s = ms / 1000 % 60
    return listOf(d to "d", h to "h", m to "m", s to "s").filter { it.first > 0 }.take(2)
        .joinToString(" ") { "${it.first}${it.second}" }.ifEmpty { "0s" }
}
