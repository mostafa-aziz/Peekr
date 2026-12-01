package dev.peekr.desktop.connection

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.util.concurrent.TimeUnit

/** A booted iOS Simulator. */
data class Simulator(val udid: String, val name: String, val runtime: String) {
    /** e.g. "iPhone 16 · iOS 18.2" */
    val label: String get() = "$name · $runtime"
}

/** An app installed on a Simulator by the user (not a built-in Apple app). */
data class SimulatorApp(
    val bundleId: String,
    val displayName: String,
    val executable: String,
    /** The app's data folder on this Mac (Documents, Library, …). */
    val dataContainer: String?,
)

/** Thin wrapper around `xcrun simctl`. Only available on macOS with Xcode installed. */
class Simctl private constructor(private val xcrun: String) {

    fun run(vararg args: String, timeoutSeconds: Long = 30): String {
        val process = ProcessBuilder(listOf(xcrun, "simctl") + args).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) process.destroy()
        return output
    }

    /** Runs a simctl command with [input] on stdin (e.g. a push payload). */
    fun runWithInput(input: String, vararg args: String): String {
        val process = ProcessBuilder(listOf(xcrun, "simctl") + args).redirectErrorStream(true).start()
        process.outputStream.use { it.write(input.toByteArray()) }
        val output = process.inputStream.bufferedReader().readText()
        if (!process.waitFor(30, TimeUnit.SECONDS)) process.destroy()
        return output
    }

    /** Starts a long-running simctl command (e.g. `spawn … log stream`) whose output the caller streams. */
    fun start(vararg args: String): Process =
        ProcessBuilder(listOf(xcrun, "simctl") + args).redirectErrorStream(true).start()

    fun bootedSimulators(): List<Simulator> {
        val root = json.parseToJsonElement(run("list", "devices", "booted", "-j")).jsonObject
        val byRuntime = root["devices"]?.jsonObject ?: return emptyList()
        return byRuntime.flatMap { (runtimeId, devices) ->
            devices.jsonArray.mapNotNull { d ->
                val o = d.jsonObject
                if (o["state"]?.jsonPrimitive?.content != "Booted") return@mapNotNull null
                Simulator(
                    udid = o["udid"]!!.jsonPrimitive.content,
                    name = o["name"]?.jsonPrimitive?.content ?: "Simulator",
                    runtime = runtimeLabel(runtimeId),
                )
            }
        }
    }

    /** User-installed apps. `simctl listapps` prints an old-style plist, which `plutil` converts to JSON. */
    fun userApps(udid: String): List<SimulatorApp> {
        val plist = run("listapps", udid)
        val converted = ProcessBuilder("plutil", "-convert", "json", "-o", "-", "-").redirectErrorStream(true).start().let { p ->
            p.outputStream.use { it.write(plist.toByteArray()) }
            p.inputStream.bufferedReader().readText().also { p.waitFor(15, TimeUnit.SECONDS) }
        }
        val apps = runCatching { json.parseToJsonElement(converted).jsonObject }.getOrNull() ?: return emptyList()
        return apps.mapNotNull { (bundleId, info) ->
            val o = info as? JsonObject ?: return@mapNotNull null
            if (o["ApplicationType"]?.jsonPrimitive?.content != "User") return@mapNotNull null
            SimulatorApp(
                bundleId = bundleId,
                displayName = o.string("CFBundleDisplayName") ?: o.string("CFBundleName") ?: bundleId,
                executable = o.string("CFBundleExecutable") ?: bundleId.substringAfterLast('.'),
                dataContainer = o.string("DataContainer")?.removePrefix("file://")?.trimEnd('/'),
            )
        }.sortedBy { it.displayName.lowercase() }
    }

    /** Bundle ids of apps currently running on the Simulator. */
    fun runningBundleIds(udid: String): Set<String> =
        run("spawn", udid, "launchctl", "list").lines()
            .mapNotNull { Regex("""UIKitApplication:([^\[\s]+)""").find(it)?.groupValues?.get(1) }
            .toSet()

    /** The app's data folder on this Mac, asked directly (listapps doesn't always include it). */
    fun dataContainer(udid: String, bundleId: String): String? =
        run("get_app_container", udid, bundleId, "data").trim().takeIf { it.startsWith("/") && File(it).isDirectory }

    private fun JsonObject.string(key: String) = this[key]?.jsonPrimitive?.content

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /** "com.apple.CoreSimulator.SimRuntime.iOS-18-2" -> "iOS 18.2" */
        fun runtimeLabel(runtimeId: String): String =
            runtimeId.substringAfterLast('.').let { r ->
                val platform = r.substringBefore('-')
                val version = r.substringAfter('-', "").replace('-', '.')
                if (version.isEmpty()) platform else "$platform $version"
            }

        /** Null unless this is a Mac with Xcode's command-line tools. */
        fun locate(): Simctl? {
            if (!System.getProperty("os.name").lowercase().contains("mac")) return null
            val xcrun = File("/usr/bin/xcrun").takeIf { it.canExecute() } ?: return null
            val simctl = Simctl(xcrun.absolutePath)
            return simctl.takeIf { runCatching { it.run("help", timeoutSeconds = 10).contains("simctl") }.getOrDefault(false) }
        }
    }
}
