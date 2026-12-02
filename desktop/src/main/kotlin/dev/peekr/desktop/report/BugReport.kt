package dev.peekr.desktop.report

import dev.peekr.desktop.connection.AppConnection
import dev.peekr.desktop.connection.AppTarget
import dev.peekr.desktop.connection.NetworkCall
import dev.peekr.desktop.flags.FlagOverrides
import dev.peekr.protocol.CrashList
import dev.peekr.protocol.CrashReport
import dev.peekr.protocol.DatabaseList
import dev.peekr.protocol.LogEntry
import dev.peekr.protocol.NetworkRequest
import dev.peekr.protocol.NetworkResponse
import dev.peekr.protocol.PeekrProtocol
import dev.peekr.protocol.PrefEdit
import dev.peekr.protocol.PrefFile
import dev.peekr.protocol.QueryResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Who and what a report is about. */
@Serializable
data class ReportInfo(
    val formatVersion: Int = BugReports.FORMAT_VERSION,
    val createdAt: Long,
    val peekrVersion: String,
    val appName: String,
    val packageName: String,
    val appVersion: String? = null,
    /** "Android" or "iOS Simulator". */
    val platform: String,
    /** e.g. "Pixel 8 · Android 15 (API 35)". */
    val device: String,
    /** Whether the app had the Peekr SDK (network calls are only captured with it). */
    val hasSdk: Boolean,
    /** What the person saving it wrote: what they did and what went wrong. */
    val note: String = "",
)

@Serializable
data class ReportCall(val request: NetworkRequest, val response: NetworkResponse? = null)

/** Everything in a .peekr file except the screenshot, which is stored next to it as a PNG. */
@Serializable
data class BugReport(
    val info: ReportInfo,
    val logs: List<LogEntry> = emptyList(),
    val network: List<ReportCall> = emptyList(),
    val crashes: List<CrashReport> = emptyList(),
    val prefs: List<PrefFile> = emptyList(),
    /** Feature flags overridden in Peekr when the report was saved. */
    val flagOverrides: Map<String, String> = emptyMap(),
)

/** Device facts and a screenshot, provided by whatever talks to the device (adb or simctl). */
interface ReportDeviceInfo {
    fun device(target: AppTarget): String
    fun platform(target: AppTarget): String
    fun appVersion(target: AppTarget): String?
    fun screenshotPng(target: AppTarget): ByteArray?
}

/**
 * A .peekr file: a zip holding `report.json` ([BugReport]) and, when one could be taken, `screenshot.png`.
 * Someone else opens it in Peekr and browses the logs, network calls, crashes and preferences as they were.
 */
object BugReports {
    const val FORMAT_VERSION = 1
    const val EXTENSION = "peekr"
    private const val REPORT_ENTRY = "report.json"
    private const val SCREENSHOT_ENTRY = "screenshot.png"

    /** Collects what Peekr currently has for [target]. Parts that fail (e.g. the app is gone) are left out. */
    suspend fun capture(target: AppTarget, deviceInfo: ReportDeviceInfo?, note: String, peekrVersion: String): Pair<BugReport, ByteArray?> =
        withContext(Dispatchers.IO) {
            runCatching { target.refreshPrefs() }
            val crashes = runCatching { target.listCrashes().crashes }.getOrDefault(emptyList())
            val overrides = runCatching { FlagOverrides(target).current() }.getOrDefault(emptyMap())
            val conn = target as? AppConnection
            val info = ReportInfo(
                createdAt = System.currentTimeMillis(),
                peekrVersion = peekrVersion,
                appName = target.title.value,
                packageName = target.packageName,
                appVersion = conn?.hello?.value?.versionName ?: runCatching { deviceInfo?.appVersion(target) }.getOrNull(),
                platform = deviceInfo?.platform(target) ?: "Android",
                device = runCatching { deviceInfo?.device(target) }.getOrNull() ?: target.subtitle.value,
                hasSdk = target.hasSdk,
                note = note.trim(),
            )
            val report = BugReport(
                info = info,
                logs = target.logs.value,
                network = conn?.network?.value.orEmpty().map { ReportCall(it.request, it.response) },
                crashes = crashes,
                prefs = target.prefs.value,
                flagOverrides = overrides,
            )
            report to runCatching { deviceInfo?.screenshotPng(target) }.getOrNull()
        }

    fun write(file: File, report: BugReport, screenshot: ByteArray?) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        ZipOutputStream(tmp.outputStream().buffered()).use { zip ->
            zip.putNextEntry(ZipEntry(REPORT_ENTRY))
            zip.write(PeekrProtocol.json.encodeToString(BugReport.serializer(), report).toByteArray())
            zip.closeEntry()
            if (screenshot != null) {
                zip.putNextEntry(ZipEntry(SCREENSHOT_ENTRY))
                zip.write(screenshot)
                zip.closeEntry()
            }
        }
        if (file.exists()) file.delete()
        check(tmp.renameTo(file)) { "Couldn't write ${file.absolutePath}" }
    }

    fun read(file: File): Pair<BugReport, ByteArray?> = ZipFile(file).use { zip ->
        val entry = zip.getEntry(REPORT_ENTRY) ?: error("${file.name} isn't a Peekr bug report")
        val report = PeekrProtocol.json.decodeFromString(BugReport.serializer(), zip.getInputStream(entry).readBytes().decodeToString())
        require(report.info.formatVersion <= FORMAT_VERSION) {
            "This report was saved by a newer Peekr (${report.info.peekrVersion}). Update Peekr to open it."
        }
        report to zip.getEntry(SCREENSHOT_ENTRY)?.let { zip.getInputStream(it).readBytes() }
    }

    /** e.g. "peekr-com.example.app-20261202-0931.peekr" */
    fun defaultFileName(packageName: String): String =
        "peekr-${packageName.replace(Regex("[^A-Za-z0-9._-]"), "_")}-${LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmm"))}.$EXTENSION"
}

/** An opened .peekr file, shown in the sidebar like an app: read-only, nothing is live. */
class ReportTarget(val file: File, val report: BugReport, val screenshot: ByteArray?) : AppTarget {
    override val key = "report:${file.absolutePath}"
    override val serial = key
    override val packageName = report.info.packageName
    override val hasSdk = false

    override val title: StateFlow<String> = MutableStateFlow(report.info.appName)
    override val subtitle: StateFlow<String> = MutableStateFlow("Report · ${file.name}")
    override val isAlive: StateFlow<Boolean> = MutableStateFlow(false)

    override val logs: StateFlow<List<LogEntry>> = MutableStateFlow(report.logs)
    override fun clearLogs() = Unit

    val network: StateFlow<List<NetworkCall>> = MutableStateFlow(report.network.map { NetworkCall(it.request, it.response) })

    override suspend fun listDatabases() = DatabaseList(emptyList())
    override suspend fun query(database: String, sql: String): QueryResult = error("Bug reports don't include databases")
    override val canWriteDatabase = false

    override val prefs: StateFlow<List<PrefFile>> =
        MutableStateFlow(report.prefs.map { f -> f.copy(entries = f.entries.map { it.copy(readOnly = true) }) })
    override suspend fun refreshPrefs() = Unit
    override suspend fun editPref(edit: PrefEdit) = error("A bug report is read-only")
    override val prefEditNote: String? = null

    override suspend fun listCrashes() = CrashList(report.crashes)
    override suspend fun clearCrashes() = error("A bug report is read-only")

    override fun close() = Unit
}
