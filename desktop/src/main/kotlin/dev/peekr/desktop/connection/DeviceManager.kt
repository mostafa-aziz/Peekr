package dev.peekr.desktop.connection

import dev.peekr.protocol.PeekrProtocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * Polls `adb devices`, forwards the Peekr port range on each device, and keeps
 * one [AppConnection] per (device, port). Disconnected apps stay listed so their
 * data remains visible until the app comes back.
 */
class DeviceManager(private val scope: CoroutineScope) {

    private val adb: Adb? = Adb.locate()

    private val client = OkHttpClient.Builder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(15, TimeUnit.SECONDS)
        .build()

    private val _connections = MutableStateFlow<List<AppConnection>>(emptyList())
    val connections: StateFlow<List<AppConnection>> = _connections.asStateFlow()

    private val _status = MutableStateFlow("Starting…")
    val status: StateFlow<String> = _status.asStateFlow()

    private val forwards = mutableMapOf<String, Int>() // "serial#devicePort" -> local port
    private val slots = linkedMapOf<String, AppConnection>()

    fun start() {
        scope.launch(Dispatchers.IO) {
            while (isActive) {
                runCatching { scan() }.onFailure { _status.value = "adb error: ${it.message}" }
                delay(2_000)
            }
        }
    }

    private suspend fun scan() {
        val adb = adb ?: run {
            _status.value = "adb not found. Set ANDROID_HOME or add platform-tools to PATH."
            return
        }
        val devices = adb.devices()
        _status.value = when (devices.size) {
            0 -> "No devices connected"
            1 -> "1 device"
            else -> "${devices.size} devices"
        }

        forwards.keys.filter { it.substringBefore('#') !in devices }.forEach { forwards.remove(it) }

        val ports = PeekrProtocol.DEFAULT_PORT until PeekrProtocol.DEFAULT_PORT + PeekrProtocol.PORT_RANGE
        for (serial in devices) {
            for (port in ports) {
                val key = "$serial#$port"
                val existing = slots[key]
                if (existing != null && existing.status.value != AppConnection.Status.DISCONNECTED) continue

                val localPort = forwards[key] ?: adb.forward(serial, port)?.also { forwards[key] = it } ?: continue
                val connection = AppConnection(key, serial, port, localPort, client, scope)
                if (connection.connectAndAwaitHello()) {
                    slots[key] = connection
                    publish()
                }
            }
        }
        publish()
    }

    /** Device-wide settings for [serial], or null when adb isn't available. */
    fun deviceControls(serial: String): DeviceControls? = adb?.let { DeviceControls(it, serial) }

    private fun publish() {
        _connections.value = slots.values.toList()
    }

    fun shutdown() {
        slots.values.forEach { it.close() }
        adb?.let { a -> forwards.forEach { (key, local) -> a.removeForward(key.substringBefore('#'), local) } }
        scope.cancel()
    }
}
