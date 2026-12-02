package dev.peekr.plugins

import android.os.Process
import dev.peekr.PeekrConfig
import dev.peekr.core.PeekrPlugin
import dev.peekr.core.PluginHost
import dev.peekr.core.RingBuffer
import dev.peekr.protocol.LogEntry
import dev.peekr.protocol.Logcat
import dev.peekr.protocol.Methods
import dev.peekr.protocol.PeekrProtocol
import dev.peekr.protocol.Plugins
import kotlinx.serialization.json.JsonElement

/**
 * Reads this process's own logcat stream (no READ_LOGS permission needed for your own pid),
 * so every `Log.x`, Timber call and system message for the app shows up without extra setup.
 */
internal class LogsPlugin(private val config: PeekrConfig) : PeekrPlugin {
    override val id = Plugins.LOGS

    private val buffer = RingBuffer<JsonElement>(BUFFER_SIZE)
    @Volatile private var process: java.lang.Process? = null
    @Volatile private var running = false

    override fun onStart(host: PluginHost) {
        if (!config.captureLogcat) return
        running = true
        Thread({ readLogcat(host) }, "peekr-logcat").apply { isDaemon = true }.start()
    }

    override fun onClientConnected(send: (String, JsonElement) -> Unit) {
        buffer.snapshot().forEach { send(Methods.LOG_ENTRY, it) }
    }

    override fun onStop() {
        running = false
        process?.destroy()
    }

    private fun readLogcat(host: PluginHost) {
        try {
            // Full path: Android's own logcat, not whatever else might be on the app's PATH.
            val p = ProcessBuilder("/system/bin/logcat", "-v", "threadtime", "--pid=${Process.myPid()}")
                .redirectErrorStream(true)
                .start()
            process = p
            p.inputStream.bufferedReader().useLines { lines ->
                for (line in lines) {
                    if (!running) break
                    val entry = parse(line) ?: continue
                    val payload = PeekrProtocol.toPayload(entry)
                    buffer.add(payload)
                    host.broadcast(id, Methods.LOG_ENTRY, payload)
                }
            }
        } catch (_: Throwable) {
            // logcat unavailable (e.g. some locked-down ROMs); the plugin just stays empty.
        }
    }

    companion object {
        private const val BUFFER_SIZE = 5_000

        fun parse(line: String): LogEntry? = Logcat.parseThreadtime(line)
    }
}
