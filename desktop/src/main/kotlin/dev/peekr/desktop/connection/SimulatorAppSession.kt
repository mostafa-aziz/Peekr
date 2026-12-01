package dev.peekr.desktop.connection

import dev.peekr.protocol.CrashKind
import dev.peekr.protocol.CrashList
import dev.peekr.protocol.CrashReport
import dev.peekr.protocol.DatabaseInfo
import dev.peekr.protocol.DatabaseList
import dev.peekr.protocol.LogEntry
import dev.peekr.protocol.LogLevel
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
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.w3c.dom.Element
import java.io.File
import java.sql.DriverManager
import java.sql.Types
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentLinkedQueue
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Inspects an app on an iOS Simulator without any code in the app. Simulator apps run on this
 * Mac, so their data folder is a plain directory here:
 * - logs: the Simulator's unified log for the app's process (Logger, os_log, NSLog; not print())
 * - databases: every SQLite file in the app's data folder, read *and* written in place
 * - preferences: the app's UserDefaults through the Simulator's `defaults` tool (live)
 * - crashes: the .ips crash reports macOS writes for Simulator apps
 */
class SimulatorAppSession(
    private val simctl: Simctl,
    private val simulator: Simulator,
    private val app: SimulatorApp,
    private val scope: CoroutineScope,
) : AppTarget {
    override val key = "ios:${simulator.udid}:${app.bundleId}"
    override val serial = simulator.udid
    override val packageName = app.bundleId
    override val hasSdk = false

    override val title: StateFlow<String> = MutableStateFlow(app.displayName)
    override val subtitle: StateFlow<String> = MutableStateFlow(simulator.label)
    /** The app's process name on the Mac (for performance sampling). */
    val executable: String get() = app.executable

    private val _alive = MutableStateFlow(false)
    override val isAlive: StateFlow<Boolean> = _alive.asStateFlow()

    private val _logs = MutableStateFlow<List<LogEntry>>(emptyList())
    override val logs: StateFlow<List<LogEntry>> = _logs.asStateFlow()
    private val pendingLogs = ConcurrentLinkedQueue<LogEntry>()

    private val _prefs = MutableStateFlow<List<PrefFile>>(emptyList())
    override val prefs: StateFlow<List<PrefFile>> = _prefs.asStateFlow()

    override val canWriteDatabase = true
    override val prefEditNote = "Edits go through the Simulator's preferences system; the app sees them the next time it reads the value."

    private var job: Job? = null
    @Volatile private var logStream: Process? = null
    @Volatile private var crashesClearedAt = 0L

    /** Called by DeviceManager on every scan. */
    fun setRunning(running: Boolean) {
        _alive.value = running
    }

    fun start() {
        job = scope.launch(Dispatchers.IO) {
            launch {
                while (isActive) {
                    delay(150)
                    if (pendingLogs.isNotEmpty()) {
                        val drained = generateSequence { pendingLogs.poll() }.toList()
                        _logs.update { (it + drained).takeLast(MAX_LOGS) }
                    }
                }
            }
            // Follow live straight away, and load the last few minutes alongside: reading history can
            // take a while on a slow Mac, and anything the app logged meanwhile would otherwise be
            // missed. The predicate matches the app's process by name, so restarts keep streaming.
            val predicate = "process == \"${app.executable}\""
            launch {
                val history = runCatching {
                    simctl.run("spawn", simulator.udid, "log", "show", "--style", "ndjson", "--info", "--debug", "--last", "5m", "--predicate", predicate, timeoutSeconds = 120)
                        .lineSequence().mapNotNull(::parseLogLine).toList()
                }.getOrDefault(emptyList())
                // Merge in time order ("MM-dd HH:mm:ss.SSS" sorts as text); lines seen by both are kept once.
                if (history.isNotEmpty()) _logs.update { live -> (history + live).distinct().sortedBy { it.time }.takeLast(MAX_LOGS) }
            }
            while (isActive) {
                val process = simctl.start("spawn", simulator.udid, "log", "stream", "--style", "ndjson", "--level", "debug", "--predicate", predicate)
                logStream = process
                runCatching { process.inputStream.bufferedReader().useLines { lines -> lines.mapNotNull(::parseLogLine).forEach(pendingLogs::add) } }
                delay(2_000) // the stream ended (e.g. Simulator shut down); retry
            }
        }
    }

    private fun parseLogLine(line: String): LogEntry? {
        if (!line.startsWith("{")) return null
        val o = runCatching { json.parseToJsonElement(line).jsonObject }.getOrNull() ?: return null
        val message = o.str("eventMessage") ?: return null
        val timestamp = o.str("timestamp").orEmpty() // "2026-12-01 10:15:30.123456+0100"
        val subsystem = o.str("subsystem").orEmpty()
        val category = o.str("category").orEmpty()
        return LogEntry(
            time = if (timestamp.length >= 23) timestamp.substring(5, 23) else timestamp,
            level = when (o.str("messageType")) {
                "Debug" -> LogLevel.DEBUG
                "Info" -> LogLevel.INFO
                "Default" -> LogLevel.INFO
                "Error" -> LogLevel.ERROR
                "Fault" -> LogLevel.ASSERT
                else -> LogLevel.VERBOSE
            },
            tag = when {
                subsystem.isNotEmpty() && category.isNotEmpty() -> "$subsystem/$category"
                subsystem.isNotEmpty() -> subsystem
                else -> o.str("processImagePath")?.substringAfterLast('/') ?: app.executable
            },
            message = message,
            pid = o["processID"]?.jsonPrimitive?.intOrNull ?: 0,
            tid = o["threadID"]?.jsonPrimitive?.longOrNull?.toInt() ?: 0,
        )
    }

    override fun clearLogs() {
        pendingLogs.clear()
        _logs.value = emptyList()
    }

    // ---- databases ----

    @Volatile private var dataContainer: String? = app.dataContainer

    /**
     * The app's sandbox folder on this Mac (Documents, Library, tmp), or null if it can't be found.
     * Reinstalling an app gives it a new folder, so when the remembered one is gone, ask the Simulator again.
     */
    fun dataDir(): File? {
        dataContainer?.let(::File)?.takeIf { it.isDirectory }?.let { return it }
        val current = simctl.dataContainer(simulator.udid, app.bundleId) ?: return null
        dataContainer = current
        return File(current)
    }

    /** Every SQLite file in the app's data folder, keyed by its path relative to that folder. */
    private fun databaseFiles(): Map<String, File> {
        val root = dataDir() ?: return emptyMap()
        return root.walkTopDown().maxDepth(8)
            .filter { it.isFile && it.length() >= 100 && SIDE_FILES.none { s -> it.name.endsWith(s) } && isSqlite(it) }
            .associateBy { it.relativeTo(root).invariantSeparatorsPath }
            .toSortedMap()
    }

    private fun isSqlite(file: File): Boolean = runCatching {
        file.inputStream().use { input -> String(input.readNBytes(16), Charsets.ISO_8859_1) == "SQLite format 3\u0000" }
    }.getOrDefault(false)

    override suspend fun listDatabases(): DatabaseList = withContext(Dispatchers.IO) {
        DatabaseList(
            databaseFiles().mapNotNull { (name, file) ->
                runCatching {
                    DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}").use { conn ->
                        val tables = conn.createStatement().use { st ->
                            st.executeQuery("SELECT name FROM sqlite_master WHERE type IN ('table','view') ORDER BY name").use { rs ->
                                buildList { while (rs.next()) add(rs.getString(1)) }
                            }
                        }
                        DatabaseInfo(name, file.absolutePath, file.length(), tables)
                    }
                }.getOrNull()
            },
        )
    }

    override suspend fun query(database: String, sql: String): QueryResult = withContext(Dispatchers.IO) {
        val file = requireNotNull(databaseFiles()[database]) { "No database named '$database'" }
        val statement = sql.trim().trimEnd(';')
        val firstWord = statement.lineSequence().map { it.trim() }
            .firstOrNull { it.isNotEmpty() && !it.startsWith("--") }?.substringBefore(' ')?.uppercase().orEmpty()
        DriverManager.getConnection("jdbc:sqlite:${file.absolutePath}").use { conn ->
            conn.createStatement().use { st ->
                if (firstWord !in READ_STATEMENTS) return@use QueryResult(rowsAffected = st.executeUpdate(statement))
                st.executeQuery(statement).use { rs ->
                    val meta = rs.metaData
                    val columns = (1..meta.columnCount).map { meta.getColumnName(it) }
                    val rows = ArrayList<List<String?>>()
                    var truncated = false
                    while (rs.next()) {
                        if (rows.size == MAX_ROWS) { truncated = true; break }
                        rows += columns.indices.map { i ->
                            val value = rs.getObject(i + 1)
                            when {
                                value == null -> null
                                meta.getColumnType(i + 1) == Types.BLOB || value is ByteArray -> "<blob ${(value as? ByteArray)?.size ?: "?"} bytes>"
                                else -> value.toString()
                            }
                        }
                    }
                    QueryResult(columns = columns, rows = rows, truncated = truncated)
                }
            }
        }
    }

    // ---- preferences (UserDefaults) ----

    /**
     * The app's UserDefaults live in its sandbox (Library/Preferences/<bundle id>.plist), so `defaults`
     * is given that path as the domain. Running it inside the Simulator goes through the Simulator's
     * preferences daemon, so the running app sees edits.
     */
    private fun prefsDomain(): String =
        requireNotNull(dataDir()) { "Couldn't find the app's data folder" }.resolve("Library/Preferences/${app.bundleId}").absolutePath

    override suspend fun refreshPrefs() {
        _prefs.value = withContext(Dispatchers.IO) {
            val xml = simctl.run("spawn", simulator.udid, "defaults", "export", prefsDomain(), "-")
            if (!xml.trimStart().startsWith("<?xml")) return@withContext emptyList()
            listOf(PrefFile(app.bundleId, parsePlistDict(xml)))
        }
    }

    private fun parsePlistDict(xml: String): List<PrefEntry> {
        val factory = DocumentBuilderFactory.newInstance().apply { isValidating = false; setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
        val doc = factory.newDocumentBuilder().parse(xml.byteInputStream())
        val dict = doc.getElementsByTagName("dict").item(0) as? Element ?: return emptyList()
        val children = (0 until dict.childNodes.length).mapNotNull { dict.childNodes.item(it) as? Element }
        return children.chunked(2).mapNotNull { pair ->
            val key = pair.getOrNull(0)?.takeIf { it.tagName == "key" }?.textContent ?: return@mapNotNull null
            val value = pair.getOrNull(1) ?: return@mapNotNull null
            when (value.tagName) {
                "string" -> PrefEntry(key, PrefType.STRING, value.textContent)
                "integer" -> {
                    val n = value.textContent.trim()
                    if (n.toIntOrNull() != null) PrefEntry(key, PrefType.INT, n) else PrefEntry(key, PrefType.LONG, n)
                }
                "real" -> PrefEntry(key, PrefType.FLOAT, value.textContent.trim())
                "true", "false" -> PrefEntry(key, PrefType.BOOLEAN, value.tagName)
                // Arrays, dictionaries, dates and data are shown but not editable.
                else -> PrefEntry(key, PrefType.STRING, describe(value), readOnly = true)
            }
        }.sortedBy { it.key.lowercase() }
    }

    private fun describe(e: Element): String = when (e.tagName) {
        "array" -> (0 until e.childNodes.length).mapNotNull { e.childNodes.item(it) as? Element }.joinToString(", ", "[", "]") { describe(it) }
        "dict" -> "{…}"
        "data" -> "<data>"
        "date" -> e.textContent.trim()
        "true", "false" -> e.tagName
        else -> e.textContent.trim()
    }

    override suspend fun editPref(edit: PrefEdit) = withContext(Dispatchers.IO) {
        val type = edit.type
        val out = if (type == null) {
            simctl.run("spawn", simulator.udid, "defaults", "delete", prefsDomain(), edit.key)
        } else {
            val value = requireNotNull(edit.value) { "A value is required" }
            val (flag, v) = when (type) {
                PrefType.STRING -> "-string" to value
                PrefType.INT, PrefType.LONG -> "-int" to requireNotNull(value.trim().toLongOrNull()) { "Not a whole number: $value" }.toString()
                PrefType.FLOAT -> "-float" to requireNotNull(value.trim().toDoubleOrNull()) { "Not a number: $value" }.toString()
                PrefType.BOOLEAN -> "-bool" to requireNotNull(value.trim().toBooleanStrictOrNull()) { "Expected true or false" }.toString()
                PrefType.STRING_SET -> throw IllegalArgumentException("Sets aren't supported for iOS preferences")
            }
            simctl.run("spawn", simulator.udid, "defaults", "write", prefsDomain(), edit.key, flag, v)
        }
        check(!out.contains("Could not", ignoreCase = true) && !out.contains("error", ignoreCase = true)) { out.trim() }
        refreshPrefs()
    }

    // ---- crashes ----

    override suspend fun listCrashes(): CrashList = withContext(Dispatchers.IO) {
        val dir = File(System.getProperty("user.home"), "Library/Logs/DiagnosticReports")
        val reports = dir.walkTopDown().maxDepth(2)
            .filter { it.isFile && it.extension == "ips" }
            .mapNotNull { runCatching { parseIps(it) }.getOrNull() }
            .filter { it.timestamp > crashesClearedAt }
            .sortedByDescending { it.timestamp }
            .toList()
        CrashList(reports)
    }

    /** Only hides older reports in Peekr; the files belong to macOS. */
    override suspend fun clearCrashes() {
        crashesClearedAt = System.currentTimeMillis()
    }

    /** An .ips file is a one-line JSON header followed by a JSON body. */
    private fun parseIps(file: File): CrashReport? {
        val text = file.readText()
        val headerLine = text.substringBefore('\n')
        val header = json.parseToJsonElement(headerLine).jsonObject
        if (header.str("bundleID") != app.bundleId) return null
        val body = runCatching { json.parseToJsonElement(text.substringAfter('\n')).jsonObject }.getOrNull()

        val timestamp = header.str("timestamp")?.let { t ->
            runCatching { OffsetDateTime.parse(t, IPS_TIME).toInstant().toEpochMilli() }.getOrNull()
        } ?: file.lastModified()

        val exception = body?.get("exception") as? JsonObject
        val type = exception?.str("type")
        val signal = exception?.str("signal")
        val reason = (body?.get("asi") as? JsonObject)?.values?.flatMap { (it as? JsonArray).orEmpty() }
            ?.joinToString(" ") { it.jsonPrimitive.content }?.takeIf { it.isNotBlank() }
            ?: (body?.get("termination") as? JsonObject)?.str("indicator")

        val trace = buildString {
            listOfNotNull(type, signal).takeIf { it.isNotEmpty() }?.let { appendLine(it.joinToString(" · ")) }
            reason?.let { appendLine(it) }
            body?.let { b -> appendLine(); append(triggeredThreadFrames(b)) }
        }.trim()

        return CrashReport(
            id = "ips-${file.name}",
            timestamp = timestamp,
            kind = CrashKind.JAVA_CRASH,
            title = body?.let { crashTitle(it, type, signal) } ?: reason?.lineSequence()?.firstOrNull()?.take(300) ?: "Crash",
            stackTrace = trace.ifEmpty { headerLine },
            threadName = header.str("app_name"),
        )
    }

    /**
     * A readable title. The app's own message (e.g. an exception reason) when the report has one,
     * otherwise what happened and where in the app's code: "Swift runtime failure in Sample.crash()".
     */
    private fun crashTitle(body: JsonObject, type: String?, signal: String?): String {
        val asi = (body["asi"] as? JsonObject)?.values?.flatMap { (it as? JsonArray).orEmpty() }
            ?.map { it.jsonPrimitive.content }.orEmpty()
        // Swift ("…: Fatal error: message") and Objective-C ("… reason: '…'") messages, when present.
        asi.firstNotNullOfOrNull { FATAL_ERROR.find(it)?.groupValues?.get(1) }?.let { return "Fatal error: $it".take(300) }
        asi.firstNotNullOfOrNull { EXCEPTION_REASON.find(it)?.groupValues?.get(1) }?.let { return it.take(300) }

        val frames = triggeredFrames(body)
        val symbols = frames.map { it.second }
        val what = when {
            symbols.any { "_assertionFailure" in it || "fatalErrorMessage" in it || "swift_unexpectedError" in it } -> "Swift runtime failure"
            symbols.any { "objc_exception_throw" in it } -> "Uncaught exception"
            else -> listOfNotNull(type, signal?.let { "($it)" }).joinToString(" ").ifEmpty { "Crash" }
        }
        // The first frame in the app's own binary is usually the line to look at.
        val where = frames.firstOrNull { (image, _) -> image.startsWith(app.executable) }?.second
        return if (where != null) "$what in $where" else what
    }

    /** (image name, symbol) for each frame of the crashed thread. */
    private fun triggeredFrames(body: JsonObject): List<Pair<String, String>> {
        val images = (body["usedImages"] as? JsonArray)?.map { (it as? JsonObject)?.str("name") ?: "?" }.orEmpty()
        val thread = (body["threads"] as? JsonArray)?.mapNotNull { it as? JsonObject }
            ?.firstOrNull { it["triggered"]?.jsonPrimitive?.booleanOrNull == true } ?: return emptyList()
        return (thread["frames"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty().map { f ->
            val image = f["imageIndex"]?.jsonPrimitive?.intOrNull?.let { images.getOrNull(it) } ?: "?"
            image to (f.str("symbol") ?: "?")
        }
    }

    private fun triggeredThreadFrames(body: JsonObject): String {
        val images = (body["usedImages"] as? JsonArray)?.map { (it as? JsonObject)?.str("name") ?: "?" }.orEmpty()
        val threads = (body["threads"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
        val thread = threads.firstOrNull { it["triggered"]?.jsonPrimitive?.booleanOrNull == true } ?: return ""
        val frames = (thread["frames"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
        return frames.mapIndexed { i, f ->
            val image = f["imageIndex"]?.jsonPrimitive?.intOrNull?.let { images.getOrNull(it) } ?: "?"
            val symbol = f.str("symbol") ?: "0x" + (f["imageOffset"]?.jsonPrimitive?.longOrNull?.toString(16) ?: "?")
            "  #%-3d %-28s %s".format(i, image, symbol)
        }.joinToString("\n", prefix = "Thread ${thread.str("name") ?: threads.indexOf(thread)} (crashed):\n")
    }

    private fun JsonObject.str(key: String) = (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.content

    override fun close() {
        job?.cancel()
        logStream?.destroy()
    }

    companion object {
        private const val MAX_LOGS = 20_000
        private const val MAX_ROWS = 1_000
        private val SIDE_FILES = listOf("-journal", "-wal", "-shm")
        private val READ_STATEMENTS = setOf("SELECT", "PRAGMA", "WITH", "EXPLAIN")
        private val json = Json { ignoreUnknownKeys = true }
        // "2026-12-01 10:15:30.00 +0100"
        private val IPS_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SS Z")
        private val FATAL_ERROR = Regex("Fatal error: (.+)")
        private val EXCEPTION_REASON = Regex("reason: '(.+?)'")
    }
}
