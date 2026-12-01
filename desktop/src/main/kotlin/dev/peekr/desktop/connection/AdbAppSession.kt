package dev.peekr.desktop.connection

import dev.peekr.protocol.CrashKind
import dev.peekr.protocol.CrashList
import dev.peekr.protocol.CrashReport
import dev.peekr.protocol.DatabaseInfo
import dev.peekr.protocol.DatabaseList
import dev.peekr.protocol.LogEntry
import dev.peekr.protocol.Logcat
import dev.peekr.protocol.PeekrProtocol
import dev.peekr.protocol.PrefEdit
import dev.peekr.protocol.PrefEntry
import dev.peekr.protocol.PrefFile
import dev.peekr.protocol.PrefType
import dev.peekr.protocol.QueryResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import org.w3c.dom.Element
import java.io.File
import java.nio.file.Files
import java.sql.DriverManager
import java.sql.Types
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentLinkedQueue
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Inspects a *debuggable* app without the Peekr SDK, using only adb:
 * - logs: `adb logcat --pid=<app pid>`, following the app across restarts
 * - databases: copied out with `run-as` and read on the desktop (read-only)
 * - preferences: the app's shared_prefs XML via `run-as`; edits restart the app
 * - crashes: the device's crash log buffer, plus ANRs/native crashes from exit info (API 30+)
 * Network and mocks need code inside the app, so they're SDK-only.
 */
class AdbAppSession(
    private val adb: Adb,
    override val serial: String,
    override val packageName: String,
    deviceLabel: String,
    private val scope: CoroutineScope,
) : AppTarget {
    override val key = "adb:$serial:$packageName"
    override val hasSdk = false

    override val title: StateFlow<String> = MutableStateFlow(packageName)
    // The sidebar's "adb" tag already says how it's connected.
    override val subtitle: StateFlow<String> = MutableStateFlow(deviceLabel)
    private val _alive = MutableStateFlow(true)
    override val isAlive: StateFlow<Boolean> = _alive.asStateFlow()

    private val _logs = MutableStateFlow<List<LogEntry>>(emptyList())
    override val logs: StateFlow<List<LogEntry>> = _logs.asStateFlow()
    private val pendingLogs = ConcurrentLinkedQueue<LogEntry>()

    private val _prefs = MutableStateFlow<List<PrefFile>>(emptyList())
    override val prefs: StateFlow<List<PrefFile>> = _prefs.asStateFlow()

    override val canWriteDatabase = false
    override val prefEditNote = "Without the Peekr SDK, saving a change restarts the app so it reads the new value."

    private val workDir: File = Files.createTempDirectory("peekr-${packageName.replace('.', '_')}").toFile()
    private var watchJob: Job? = null
    @Volatile private var logcat: Process? = null
    @Volatile private var crashesClearedAt = 0L

    fun start() {
        watchJob = scope.launch(Dispatchers.IO) {
            var currentPid: String? = null
            launch {
                while (isActive) {
                    delay(150)
                    if (pendingLogs.isNotEmpty()) {
                        val drained = generateSequence { pendingLogs.poll() }.toList()
                        _logs.update { (it + drained).takeLast(MAX_LOGS) }
                    }
                }
            }
            while (isActive) {
                val pid = runCatching { adb.shell(serial, "pidof $packageName").trim().split(Regex("\\s+")).firstOrNull() }
                    .getOrNull()?.takeIf { it.isNotEmpty() && it.all(Char::isDigit) }
                _alive.value = pid != null
                if (pid != null && pid != currentPid) {
                    currentPid = pid
                    followLogcat(pid)
                }
                delay(2_000)
            }
        }
    }

    /** Streams logcat for [pid]. A restarted app gets a new pid, so this is called again. */
    private fun followLogcat(pid: String) {
        logcat?.destroy()
        val process = adb.start("-s", serial, "logcat", "-v", "threadtime", "--pid=$pid")
        logcat = process
        Thread({
            runCatching {
                process.inputStream.bufferedReader().useLines { lines ->
                    lines.forEach { line -> Logcat.parseThreadtime(line)?.let(pendingLogs::add) }
                }
            }
        }, "peekr-adb-logcat-$packageName").apply { isDaemon = true }.start()
    }

    override fun clearLogs() {
        pendingLogs.clear()
        _logs.value = emptyList()
    }

    // ---- databases ----

    private fun runAs(command: String) = adb.shell(serial, "run-as $packageName $command")

    private fun listDir(dir: String): List<String> =
        runAs("ls -1 $dir").lines().map { it.trim() }
            .filter { it.isNotEmpty() && !it.contains("No such file") && !it.startsWith("run-as:") && !it.startsWith("ls:") }

    /** Copies a database (plus its WAL) out of the app; returns the local copy. */
    private fun pullDatabase(name: String): File {
        val dir = File(workDir, "db").apply { mkdirs() }
        val present = listDir("databases").toSet()
        require(name in present) { "No database named '$name'" }
        listOf(name, "$name-wal", "$name-shm").forEach { file ->
            val local = File(dir, file)
            local.delete()
            if (file in present) {
                check(adb.execOutToFile(serial, "run-as $packageName cat databases/$file", local)) { "Couldn't copy $file from the device" }
            }
        }
        return File(dir, name)
    }

    private fun <T> withDatabase(name: String, block: (java.sql.Connection) -> T): T {
        val local = pullDatabase(name)
        // Read-write on the *copy* so SQLite can fold in the WAL; nothing is written back to the device.
        return DriverManager.getConnection("jdbc:sqlite:${local.absolutePath}").use(block)
    }

    override suspend fun listDatabases(): DatabaseList = withContext(Dispatchers.IO) {
        val names = listDir("databases").filterNot { n -> SIDE_FILES.any { n.endsWith(it) } }.sorted()
        DatabaseList(
            names.mapNotNull { name ->
                runCatching {
                    withDatabase(name) { conn ->
                        val tables = conn.createStatement().use { st ->
                            st.executeQuery("SELECT name FROM sqlite_master WHERE type IN ('table','view') ORDER BY name").use { rs ->
                                buildList { while (rs.next()) add(rs.getString(1)) }
                            }
                        }
                        DatabaseInfo(name, "databases/$name", File(workDir, "db/$name").length(), tables)
                    }
                }.getOrNull()
            },
        )
    }

    override suspend fun query(database: String, sql: String): QueryResult = withContext(Dispatchers.IO) {
        val statement = sql.trim().trimEnd(';')
        val firstWord = statement.lineSequence().map { it.trim() }
            .firstOrNull { it.isNotEmpty() && !it.startsWith("--") }?.substringBefore(' ')?.uppercase().orEmpty()
        require(firstWord in READ_STATEMENTS) {
            "Without the Peekr SDK the database is read-only (Peekr reads a copy). Add the SDK to run $firstWord statements."
        }
        withDatabase(database) { conn ->
            conn.createStatement().use { st ->
                st.executeQuery(statement).use { rs ->
                    val meta = rs.metaData
                    val columns = (1..meta.columnCount).map { meta.getColumnName(it) }
                    val rows = ArrayList<List<String?>>()
                    var truncated = false
                    while (rs.next()) {
                        if (rows.size == MAX_ROWS) { truncated = true; break }
                        rows += columns.indices.map { i ->
                            val col = i + 1
                            val value = rs.getObject(col)
                            when {
                                value == null -> null
                                meta.getColumnType(col) == Types.BLOB || value is ByteArray -> "<blob ${(value as? ByteArray)?.size ?: "?"} bytes>"
                                else -> value.toString()
                            }
                        }
                    }
                    QueryResult(columns = columns, rows = rows, truncated = truncated)
                }
            }
        }
    }

    // ---- preferences ----

    override suspend fun refreshPrefs() {
        _prefs.value = withContext(Dispatchers.IO) {
            listDir("shared_prefs").filter { it.endsWith(".xml") }.sorted().map { file ->
                PrefFile(file.removeSuffix(".xml"), readPrefsXml(file))
            }
        }
    }

    private fun readPrefsXml(file: String): List<PrefEntry> {
        val local = File(workDir, "prefs-$file")
        if (!adb.execOutToFile(serial, "run-as $packageName cat shared_prefs/$file", local) || local.length() == 0L) return emptyList()
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(local)
        val nodes = doc.documentElement.childNodes
        return (0 until nodes.length).mapNotNull { i -> (nodes.item(i) as? Element)?.let(::toEntry) }.sortedBy { it.key }
    }

    private fun toEntry(e: Element): PrefEntry? {
        val key = e.getAttribute("name")
        return when (e.tagName) {
            "string" -> PrefEntry(key, PrefType.STRING, e.textContent)
            "int" -> PrefEntry(key, PrefType.INT, e.getAttribute("value"))
            "long" -> PrefEntry(key, PrefType.LONG, e.getAttribute("value"))
            "float" -> PrefEntry(key, PrefType.FLOAT, e.getAttribute("value"))
            "boolean" -> PrefEntry(key, PrefType.BOOLEAN, e.getAttribute("value"))
            "set" -> {
                val children = e.getElementsByTagName("string")
                val values = (0 until children.length).map { children.item(it).textContent }.sorted()
                PrefEntry(key, PrefType.STRING_SET, PeekrProtocol.json.encodeToString(STRING_LIST, values))
            }
            else -> null
        }
    }

    override suspend fun editPref(edit: PrefEdit) = withContext(Dispatchers.IO) {
        val fileName = "${edit.file}.xml"
        val current = readPrefsXml(fileName).associateBy { it.key }.toMutableMap()
        val type = edit.type
        if (type == null) {
            current.remove(edit.key)
        } else {
            val value = requireNotNull(edit.value) { "A value is required" }.let { if (type == PrefType.STRING) it else it.trim() }
            when (type) {
                PrefType.INT -> requireNotNull(value.toIntOrNull()) { "Not an int: $value" }
                PrefType.LONG -> requireNotNull(value.toLongOrNull()) { "Not a long: $value" }
                PrefType.FLOAT -> requireNotNull(value.toFloatOrNull()) { "Not a float: $value" }
                PrefType.BOOLEAN -> requireNotNull(value.toBooleanStrictOrNull()) { "Expected true or false" }
                PrefType.STRING_SET -> PeekrProtocol.json.decodeFromString(STRING_LIST, value)
                PrefType.STRING -> Unit
            }
            current[edit.key] = PrefEntry(edit.key, type, value)
        }

        // The app keeps prefs in memory and rewrites the file on its next save, so stop it first,
        // replace the file (and any stale backup, which Android would otherwise restore), then relaunch.
        val wasRunning = _alive.value
        adb.shell(serial, "am force-stop $packageName")
        val out = adb.execIn(serial, "run-as $packageName sh -c 'cat > shared_prefs/$fileName && rm -f shared_prefs/$fileName.bak'", toXml(current.values).toByteArray())
        check(!out.contains("run-as:") && !out.contains("Permission denied")) { "Couldn't write $fileName: ${out.trim()}" }
        if (wasRunning) adb.shell(serial, "monkey -p $packageName -c android.intent.category.LAUNCHER 1")
        refreshPrefs()
    }

    private fun toXml(entries: Collection<PrefEntry>): String = buildString {
        append("<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>\n")
        entries.sortedBy { it.key }.forEach { e ->
            val name = escape(e.key)
            when (e.type) {
                PrefType.STRING -> append("    <string name=\"$name\">${escape(e.value)}</string>\n")
                PrefType.INT -> append("    <int name=\"$name\" value=\"${e.value}\" />\n")
                PrefType.LONG -> append("    <long name=\"$name\" value=\"${e.value}\" />\n")
                PrefType.FLOAT -> append("    <float name=\"$name\" value=\"${e.value}\" />\n")
                PrefType.BOOLEAN -> append("    <boolean name=\"$name\" value=\"${e.value}\" />\n")
                PrefType.STRING_SET -> {
                    append("    <set name=\"$name\">\n")
                    PeekrProtocol.json.decodeFromString(STRING_LIST, e.value).forEach { append("        <string>${escape(it)}</string>\n") }
                    append("    </set>\n")
                }
            }
        }
        append("</map>\n")
    }

    private fun escape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    // ---- crashes ----

    override suspend fun listCrashes(): CrashList = withContext(Dispatchers.IO) {
        val reports = javaCrashesFromLogcat() + exitInfoCrashes()
        CrashList(reports.filter { it.timestamp > crashesClearedAt }.sortedByDescending { it.timestamp })
    }

    /** Only hides older crashes in Peekr; the device's crash buffer is shared with other apps. */
    override suspend fun clearCrashes() {
        crashesClearedAt = System.currentTimeMillis()
    }

    private fun javaCrashesFromLogcat(): List<CrashReport> {
        val entries = adb.run("-s", serial, "logcat", "-b", "crash", "-d", "-v", "threadtime").lines().mapNotNull(Logcat::parseThreadtime)
        val reports = mutableListOf<CrashReport>()
        var i = 0
        while (i < entries.size) {
            val start = entries[i]
            if (start.tag == "AndroidRuntime" && start.message.startsWith("FATAL EXCEPTION")) {
                val block = entries.drop(i).takeWhile { it.pid == start.pid && it.tag == "AndroidRuntime" }
                val process = block.firstOrNull { it.message.startsWith("Process: ") }?.message?.removePrefix("Process: ")?.substringBefore(',')
                if (process?.substringBefore(':') == packageName) {
                    val trace = block.filterNot { it.message.startsWith("FATAL EXCEPTION") || it.message.startsWith("Process: ") }
                        .joinToString("\n") { it.message }
                    reports += CrashReport(
                        id = "logcat-${start.pid}-${start.time}",
                        timestamp = logcatTimeToEpoch(start.time),
                        kind = CrashKind.JAVA_CRASH,
                        title = trace.lineSequence().firstOrNull().orEmpty().take(300),
                        stackTrace = trace,
                        threadName = start.message.removePrefix("FATAL EXCEPTION:").trim(),
                    )
                }
                i += block.size.coerceAtLeast(1)
            } else {
                i++
            }
        }
        return reports
    }

    /** ANRs and native crashes from `dumpsys activity exit-info` (Android 11+). Java crashes come from logcat. */
    private fun exitInfoCrashes(): List<CrashReport> {
        val text = runCatching { adb.shell(serial, "dumpsys activity exit-info $packageName") }.getOrDefault("")
        return text.split("ApplicationExitInfo #").drop(1).mapNotNull { block ->
            val reason = Regex("""reason=(\d+)""").find(block)?.groupValues?.get(1)?.toIntOrNull() ?: return@mapNotNull null
            val kind = when (reason) {
                6 -> CrashKind.ANR
                5 -> CrashKind.NATIVE_CRASH
                else -> return@mapNotNull null
            }
            val time = Regex("""timestamp=(\d{4}-\d\d-\d\d \d\d:\d\d:\d\d\.\d+)""").find(block)?.groupValues?.get(1)
            val epoch = time?.let { runCatching { LocalDateTime.parse(it, EXIT_INFO_TIME).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli() }.getOrNull() } ?: 0L
            val description = Regex("""description=([^\n]*)""").find(block)?.groupValues?.get(1)?.trim().orEmpty()
            CrashReport(
                id = "exit-$reason-$epoch",
                timestamp = epoch,
                kind = kind,
                title = description.ifEmpty { if (kind == CrashKind.ANR) "Application Not Responding" else "Native crash" },
                stackTrace = block.trim().lines().joinToString("\n") { it.trim() },
            )
        }
    }

    private fun logcatTimeToEpoch(time: String): Long = runCatching {
        LocalDateTime.parse("${LocalDateTime.now().year}-$time", LOGCAT_TIME).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    }.getOrDefault(0L)

    override fun close() {
        watchJob?.cancel()
        logcat?.destroy()
        workDir.deleteRecursively()
    }

    companion object {
        private const val MAX_LOGS = 20_000
        private const val MAX_ROWS = 1_000
        private val SIDE_FILES = listOf("-journal", "-wal", "-shm")
        private val READ_STATEMENTS = setOf("SELECT", "PRAGMA", "WITH", "EXPLAIN")
        private val STRING_LIST = ListSerializer(String.serializer())
        private val LOGCAT_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS")
        private val EXIT_INFO_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS")
    }
}
