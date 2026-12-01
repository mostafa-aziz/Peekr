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
 * Polls `adb devices` and finds apps to inspect on each device:
 * - apps with the Peekr SDK: one [AppConnection] per forwarded Peekr port;
 * - any other running *debuggable* app: an [AdbAppSession] (adb-only mode).
 * Apps that stop stay listed (greyed out) so their data remains visible until they come back.
 */
class DeviceManager(private val scope: CoroutineScope) {

    private val adb: Adb? = Adb.locate()

    private val client = OkHttpClient.Builder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(15, TimeUnit.SECONDS)
        .build()

    private val _connections = MutableStateFlow<List<AppConnection>>(emptyList())
    /** Apps connected through the SDK. */
    val connections: StateFlow<List<AppConnection>> = _connections.asStateFlow()

    private val _targets = MutableStateFlow<List<AppTarget>>(emptyList())
    /** Everything inspectable: SDK apps first, then adb-only apps. */
    val targets: StateFlow<List<AppTarget>> = _targets.asStateFlow()

    private val _devices = MutableStateFlow<List<String>>(emptyList())
    val devices: StateFlow<List<String>> = _devices.asStateFlow()

    private val _status = MutableStateFlow("Starting…")
    val status: StateFlow<String> = _status.asStateFlow()

    private val forwards = mutableMapOf<String, Int>() // "serial#devicePort" -> local port
    private val slots = linkedMapOf<String, AppConnection>()

    private val adbSessions = linkedMapOf<String, AdbAppSession>() // AdbAppSession.key -> session
    private val debuggable = mutableMapOf<String, Boolean>()         // "serial|package" -> run-as works
    private val deviceLabels = mutableMapOf<String, String>()        // serial -> model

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
        _devices.value = devices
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
            runCatching { discoverDebuggableApps(adb, serial) }
        }
        publish()
    }

    /** Lists running processes and starts an adb-only session for each debuggable app. */
    private fun discoverDebuggableApps(adb: Adb, serial: String) {
        val running = adb.shell(serial, "ps -A -o NAME").lines()
            .map { it.trim().substringBefore(':') }
            .filter { it.contains('.') && !it.contains('/') && SYSTEM_PREFIXES.none(it::startsWith) }
            .toSet()

        var checksLeft = MAX_NEW_CHECKS_PER_SCAN
        for (pkg in running) {
            val cacheKey = "$serial|$pkg"
            val isDebuggable = debuggable[cacheKey] ?: run {
                if (checksLeft-- <= 0) return@run null
                // `run-as` only works for debuggable apps; it prints "uid=..." when it does.
                adb.shell(serial, "run-as $pkg id").trimStart().startsWith("uid=").also { debuggable[cacheKey] = it }
            } ?: continue
            if (!isDebuggable) continue

            val sessionKey = "adb:$serial:$pkg"
            if (sessionKey !in adbSessions) {
                val label = deviceLabels.getOrPut(serial) { adb.shell(serial, "getprop ro.product.model").trim().ifEmpty { serial } }
                adbSessions[sessionKey] = AdbAppSession(adb, serial, pkg, label, scope).also { it.start() }
            }
        }
    }

    /** Device-wide settings for [serial], or null when adb isn't available. */
    fun deviceControls(serial: String): DeviceControls? = adb?.let { DeviceControls(it, serial) }

    private fun publish() {
        val sdk = slots.values.toList()
        _connections.value = sdk
        // An app with the SDK connected is shown once, as the SDK entry (it can do everything adb-only can).
        val sdkApps = sdk.filter { it.status.value == AppConnection.Status.CONNECTED }.map { "${it.serial}|${it.packageName}" }.toSet()
        val adbOnly = adbSessions.values.filter { "${it.serial}|${it.packageName}" !in sdkApps }
        _targets.value = sdk + adbOnly
    }

    fun shutdown() {
        slots.values.forEach { it.close() }
        adbSessions.values.forEach { it.close() }
        adb?.let { a -> forwards.forEach { (key, local) -> a.removeForward(key.substringBefore('#'), local) } }
        scope.cancel()
    }

    private companion object {
        /** Debuggable checks per device per scan, so a phone full of apps doesn't stall the first scans. */
        const val MAX_NEW_CHECKS_PER_SCAN = 15
        /** System processes that are never debuggable on a normal device; skipping them saves adb calls. */
        val SYSTEM_PREFIXES = listOf("com.android.", "com.google.android.", "android.", "com.qualcomm.", "com.samsung.", "com.sec.", "vendor.")
    }
}
