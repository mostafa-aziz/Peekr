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

/** A connected Android device/emulator (adb serial) or a booted iOS Simulator (udid). */
data class DeviceRef(val id: String, val label: String, val isIos: Boolean)

/**
 * Finds apps to inspect, every 2 seconds:
 * - Android (adb): apps with the Peekr SDK ([AppConnection]) and any other running debuggable app ([AdbAppSession]);
 * - iOS (macOS with Xcode): every app installed on a booted Simulator ([SimulatorAppSession]).
 * Apps that stop stay listed (greyed out) so their data remains visible until they come back.
 */
class DeviceManager(private val scope: CoroutineScope) {

    private val adb: Adb? = Adb.locate()
    private val simctl: Simctl? = Simctl.locate()

    private val client = OkHttpClient.Builder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(15, TimeUnit.SECONDS)
        .build()

    private val _connections = MutableStateFlow<List<AppConnection>>(emptyList())
    /** Apps connected through the SDK. */
    val connections: StateFlow<List<AppConnection>> = _connections.asStateFlow()

    private val _targets = MutableStateFlow<List<AppTarget>>(emptyList())
    /** Everything inspectable: SDK apps, then adb-only apps, then Simulator apps. */
    val targets: StateFlow<List<AppTarget>> = _targets.asStateFlow()

    private val _devices = MutableStateFlow<List<DeviceRef>>(emptyList())
    val devices: StateFlow<List<DeviceRef>> = _devices.asStateFlow()

    private val _status = MutableStateFlow("Starting…")
    val status: StateFlow<String> = _status.asStateFlow()

    private val forwards = mutableMapOf<String, Int>() // "serial#devicePort" -> local port
    private val slots = linkedMapOf<String, AppConnection>()

    private val adbSessions = linkedMapOf<String, AdbAppSession>()
    private val debuggable = mutableMapOf<String, Boolean>()   // "serial|package" -> run-as works
    private val deviceLabels = mutableMapOf<String, String>()  // serial -> model

    private val simulators = linkedMapOf<String, Simulator>()
    private val simSessions = linkedMapOf<String, SimulatorAppSession>()
    private val simApps = mutableMapOf<String, List<SimulatorApp>>() // udid -> installed user apps
    private var scanCount = 0L

    fun start() {
        scope.launch(Dispatchers.IO) {
            while (isActive) {
                runCatching { scan() }.onFailure { _status.value = "Error: ${it.message}" }
                scanCount++
                delay(2_000)
            }
        }
    }

    private suspend fun scan() {
        val androidDevices = adb?.let { scanAndroid(it) }.orEmpty()
        val sims = simctl?.let { runCatching { scanSimulators(it) }.getOrDefault(emptyList()) }.orEmpty()

        _devices.value = androidDevices.map { DeviceRef(it, deviceLabels[it] ?: it, isIos = false) } +
            sims.map { DeviceRef(it.udid, it.label, isIos = true) }

        val count = androidDevices.size + sims.size
        _status.value = when {
            adb == null && simctl == null -> "adb not found. Set ANDROID_HOME or add platform-tools to PATH."
            count == 0 -> if (simctl != null) "No devices or Simulators" else "No devices connected"
            count == 1 -> "1 device"
            else -> "$count devices"
        }
        publish()
    }

    // ---- Android ----

    private suspend fun scanAndroid(adb: Adb): List<String> {
        val devices = adb.devices()
        forwards.keys.filter { it.substringBefore('#') !in devices }.forEach { forwards.remove(it) }

        val ports = PeekrProtocol.DEFAULT_PORT until PeekrProtocol.DEFAULT_PORT + PeekrProtocol.PORT_RANGE
        for (serial in devices) {
            deviceLabels.getOrPut(serial) { adb.shell(serial, "getprop ro.product.model").trim().ifEmpty { serial } }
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
        return devices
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
                adbSessions[sessionKey] = AdbAppSession(adb, serial, pkg, deviceLabels[serial] ?: serial, scope).also { it.start() }
            }
        }
    }

    // ---- iOS Simulators ----

    private fun scanSimulators(simctl: Simctl): List<Simulator> {
        val booted = simctl.bootedSimulators()
        booted.forEach { simulators[it.udid] = it }
        for (sim in booted) {
            // The installed-app list changes rarely and costs more to read: refresh every ~10 seconds.
            val apps = if (sim.udid !in simApps || scanCount % 5 == 0L) {
                simctl.userApps(sim.udid).also { simApps[sim.udid] = it }
            } else {
                simApps.getValue(sim.udid)
            }
            val running = runCatching { simctl.runningBundleIds(sim.udid) }.getOrDefault(emptySet())
            for (app in apps) {
                val key = "ios:${sim.udid}:${app.bundleId}"
                val session = simSessions.getOrPut(key) { SimulatorAppSession(simctl, sim, app, scope).also { it.start() } }
                session.setRunning(app.bundleId in running)
            }
        }
        // Apps on Simulators that were shut down stay listed, greyed out.
        val bootedIds = booted.map { it.udid }.toSet()
        simSessions.values.filter { it.serial !in bootedIds }.forEach { it.setRunning(false) }
        return booted
    }

    /** Device-wide settings for an Android device, or null when adb isn't available. */
    fun deviceControls(serial: String): DeviceControls? = adb?.let { DeviceControls(it, serial) }

    /** Toggles and actions for a booted Simulator. */
    fun simulatorControls(udid: String): SimulatorControls? {
        val simctl = simctl ?: return null
        val sim = simulators[udid] ?: return null
        return SimulatorControls(simctl, sim)
    }

    /** Restart, clear data and permissions for [target], or null when the needed tool (adb/simctl) is missing. */
    fun appActions(target: AppTarget): AppActions? = when (target) {
        is SimulatorAppSession -> simctl?.let { SimulatorAppActions(it, target.serial, target.packageName, target::dataDir) }
        else -> adb?.let { AdbAppActions(it, target.serial, target.packageName) }
    }

    /** CPU, memory and frame sampling for [target], or null when the needed tool (adb/simctl) is missing. */
    fun performance(target: AppTarget): PerformanceSource? = when (target) {
        is SimulatorAppSession -> simctl?.let { SimulatorPerformance(target.serial, target.executable) }
        else -> adb?.let { AdbPerformance(it, target.serial, target.packageName) }
    }

    /** (bundle id, display name) of the apps installed on a Simulator, e.g. for sending pushes. */
    fun simulatorApps(udid: String): List<Pair<String, String>> = simApps[udid].orEmpty().map { it.bundleId to it.displayName }

    private fun publish() {
        val sdk = slots.values.toList()
        _connections.value = sdk
        // An app with the SDK connected is shown once, as the SDK entry (it can do everything adb-only can).
        val sdkApps = sdk.filter { it.status.value == AppConnection.Status.CONNECTED }.map { "${it.serial}|${it.packageName}" }.toSet()
        val adbOnly = adbSessions.values.filter { "${it.serial}|${it.packageName}" !in sdkApps }
        // Running Simulator apps first, so the one you just launched is easy to find.
        val ios = simSessions.values.sortedByDescending { it.isAlive.value }
        _targets.value = sdk + adbOnly + ios
    }

    fun shutdown() {
        slots.values.forEach { it.close() }
        adbSessions.values.forEach { it.close() }
        simSessions.values.forEach { it.close() }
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
