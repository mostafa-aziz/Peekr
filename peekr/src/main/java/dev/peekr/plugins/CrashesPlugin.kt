package dev.peekr.plugins

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import dev.peekr.core.PeekrPlugin
import dev.peekr.core.PluginHost
import dev.peekr.protocol.CrashKind
import dev.peekr.protocol.CrashList
import dev.peekr.protocol.CrashReport
import dev.peekr.protocol.Methods
import dev.peekr.protocol.PeekrProtocol
import dev.peekr.protocol.Plugins
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.util.UUID

/**
 * - Java/Kotlin crashes: an uncaught-exception handler that writes the crash to disk and then
 *   hands off to the previous handler (so Crashlytics & co. keep working).
 * - ANRs and native crashes (API 30+): read from ApplicationExitInfo.
 * Crashes kill the process, so reports are shown when the app is next launched.
 */
internal class CrashesPlugin(private val context: Context) : PeekrPlugin {
    override val id = Plugins.CRASHES

    private val dir = File(context.filesDir, "peekr/crashes")
    private val clearedAtFile = File(context.filesDir, "peekr/crashes_cleared_at")

    override fun onStart(host: PluginHost) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching { save(thread, throwable) }
            if (previous != null) {
                previous.uncaughtException(thread, throwable)
            } else {
                android.os.Process.killProcess(android.os.Process.myPid())
                kotlin.system.exitProcess(10)
            }
        }
    }

    override fun handle(method: String, payload: JsonElement): JsonElement = when (method) {
        Methods.CRASHES_LIST -> PeekrProtocol.toPayload(CrashList(list()))
        Methods.CRASHES_CLEAR -> {
            dir.listFiles()?.forEach { it.delete() }
            clearedAtFile.parentFile?.mkdirs()
            clearedAtFile.writeText(System.currentTimeMillis().toString())
            JsonNull
        }
        else -> super.handle(method, payload)
    }

    private fun save(thread: Thread, throwable: Throwable) {
        dir.mkdirs()
        val trace = StringWriter().also { throwable.printStackTrace(PrintWriter(it)) }.toString()
        val report = CrashReport(
            id = UUID.randomUUID().toString(),
            timestamp = System.currentTimeMillis(),
            kind = CrashKind.JAVA_CRASH,
            title = "${throwable.javaClass.name}: ${throwable.message.orEmpty()}".take(300),
            stackTrace = trace,
            threadName = thread.name,
        )
        File(dir, "${report.timestamp}-${report.id}.json")
            .writeText(PeekrProtocol.json.encodeToString(CrashReport.serializer(), report))
    }

    private fun list(): List<CrashReport> {
        val own = dir.listFiles { f -> f.extension == "json" }.orEmpty().mapNotNull { file ->
            runCatching { PeekrProtocol.json.decodeFromString(CrashReport.serializer(), file.readText()) }.getOrNull()
        }
        val system = if (Build.VERSION.SDK_INT >= 30) exitInfoReports() else emptyList()
        return (own + system).sortedByDescending { it.timestamp }
    }

    @android.annotation.TargetApi(30)
    private fun exitInfoReports(): List<CrashReport> {
        val clearedAt = runCatching { clearedAtFile.readText().toLong() }.getOrDefault(0L)
        val am = context.getSystemService(ActivityManager::class.java) ?: return emptyList()
        return am.getHistoricalProcessExitReasons(context.packageName, 0, 30)
            .filter { it.timestamp > clearedAt }
            .mapNotNull { info ->
                val kind = when (info.reason) {
                    ApplicationExitInfo.REASON_ANR -> CrashKind.ANR
                    ApplicationExitInfo.REASON_CRASH_NATIVE -> CrashKind.NATIVE_CRASH
                    else -> return@mapNotNull null
                }
                // ANR traces are text; native tombstones are protobuf on API 31+, so skip those.
                val trace = if (kind == CrashKind.ANR) {
                    runCatching { info.traceInputStream?.bufferedReader()?.use { it.readText() } }.getOrNull()
                } else {
                    null
                }
                CrashReport(
                    id = "exit-${info.pid}-${info.timestamp}",
                    timestamp = info.timestamp,
                    kind = kind,
                    title = info.description ?: kind.name,
                    stackTrace = trace ?: (info.description ?: "No trace available"),
                    threadName = info.processName,
                )
            }
    }
}
