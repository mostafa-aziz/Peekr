package dev.peekr.desktop.flags

import dev.peekr.desktop.connection.AppConnection
import dev.peekr.desktop.connection.AppTarget
import dev.peekr.desktop.connection.SimulatorAppSession
import dev.peekr.protocol.FeatureFlags
import dev.peekr.protocol.FlagDefinition
import dev.peekr.protocol.FlagDefinitionList
import dev.peekr.protocol.FlagType
import dev.peekr.protocol.Methods
import dev.peekr.protocol.PeekrProtocol
import dev.peekr.protocol.Plugins
import dev.peekr.protocol.PrefEdit
import dev.peekr.protocol.PrefType
import java.io.File

/** A flag as shown in Peekr: its definition plus the current override, if any. */
data class FlagRow(val definition: FlagDefinition, val override: String?, val discovered: Boolean)

/** Imported flag definitions, remembered per app (by package / bundle id) on this computer. */
object FlagDefinitionStore {
    private val dir = File(System.getProperty("user.home"), ".peekr/flags")

    private fun file(appId: String) = File(dir, "${appId.replace(Regex("[^A-Za-z0-9._-]"), "_")}.json")

    fun load(appId: String): List<FlagDefinition> = runCatching {
        PeekrProtocol.json.decodeFromString(FlagDefinitionList.serializer(), file(appId).readText()).flags
    }.getOrDefault(emptyList())

    /** Adds [flags], replacing existing definitions with the same key. */
    fun import(appId: String, flags: List<FlagDefinition>): List<FlagDefinition> {
        val merged = (load(appId).associateBy { it.key } + flags.associateBy { it.key }).values.sortedBy { it.key }
        dir.mkdirs()
        file(appId).writeText(PeekrProtocol.json.encodeToString(FlagDefinitionList.serializer(), FlagDefinitionList(merged)))
        return merged
    }

    fun clear(appId: String) {
        file(appId).delete()
    }
}

/**
 * Reads and writes overrides for one app. They're stored in the app's own preferences (see
 * [FeatureFlags]), so this works with the SDK (live), without it (adb-only: the app restarts) and
 * on the iOS Simulator.
 */
class FlagOverrides(private val target: AppTarget) {
    private val ios = target is SimulatorAppSession

    private fun prefKey(flag: String) = if (ios) FeatureFlags.IOS_KEY_PREFIX + flag else flag
    private val prefFile get() = if (ios) target.packageName else FeatureFlags.ANDROID_PREFS_FILE

    suspend fun current(): Map<String, String> {
        target.refreshPrefs()
        return if (ios) {
            target.prefs.value.flatMap { it.entries }
                .filter { it.key.startsWith(FeatureFlags.IOS_KEY_PREFIX) }
                .associate { it.key.removePrefix(FeatureFlags.IOS_KEY_PREFIX) to it.value }
        } else {
            target.prefs.value.firstOrNull { it.name == FeatureFlags.ANDROID_PREFS_FILE }?.entries.orEmpty().associate { it.key to it.value }
        }
    }

    suspend fun set(flag: FlagDefinition, value: String) {
        val normalized = when (flag.type) {
            FlagType.BOOLEAN -> requireNotNull(value.trim().lowercase().toBooleanStrictOrNull()) { "Expected true or false" }.toString()
            FlagType.NUMBER -> value.trim().also { require(it.toDoubleOrNull() != null) { "Not a number: $value" } }
            FlagType.STRING -> value
        }
        target.editPref(PrefEdit(prefFile, prefKey(flag.key), PrefType.STRING, normalized))
    }

    suspend fun clear(flagKey: String) {
        target.editPref(PrefEdit(prefFile, prefKey(flagKey)))
    }

    /** Flags the app has read through PeekrFlags (Android with the SDK only). */
    suspend fun discovered(): List<FlagDefinition> =
        (target as? AppConnection)?.let { conn ->
            runCatching { conn.call<FlagDefinitionList>(Plugins.FLAGS, Methods.FLAGS_LIST).flags }.getOrDefault(emptyList())
        }.orEmpty()
}

/** Imported definitions win (they carry descriptions/groups); discovered ones fill gaps; stray overrides still show. */
fun mergeFlags(imported: List<FlagDefinition>, discovered: List<FlagDefinition>, overrides: Map<String, String>): List<FlagRow> {
    val byKey = LinkedHashMap<String, FlagRow>()
    discovered.forEach { byKey[it.key] = FlagRow(it, null, discovered = true) }
    imported.forEach { def ->
        val seen = byKey[def.key]?.definition
        byKey[def.key] = FlagRow(def.copy(defaultValue = def.defaultValue ?: seen?.defaultValue), null, discovered = seen != null)
    }
    overrides.keys.filter { it !in byKey }.forEach { key ->
        byKey[key] = FlagRow(FlagDefinition(key, FlagType.STRING, description = "Overridden, but not in any imported file"), null, discovered = false)
    }
    return byKey.values.map { it.copy(override = overrides[it.definition.key]) }
        .sortedWith(compareBy({ it.definition.group.lowercase() }, { it.definition.key.lowercase() }))
}

/** What to add to an app so it honours overrides. Shown in the empty state and the README. */
object FlagSnippets {
    const val ANDROID = """// build.gradle.kts: debugImplementation("io.github.mostafa-aziz:peekr:…")
//                   releaseImplementation("io.github.mostafa-aziz:peekr-noop:…")
val enabled = PeekrFlags.boolean("new_checkout", default = remoteConfig.getBoolean("new_checkout"))
val title = PeekrFlags.string("welcome_title", default = remoteConfig.getString("welcome_title"))"""

    const val IOS = """// Add to your app (debug builds read Peekr's overrides; release builds ignore them).
enum PeekrFlags {
    static func bool(_ key: String, default value: Bool) -> Bool {
        override(key).map { $0 == "true" } ?? value
    }
    static func string(_ key: String, default value: String) -> String { override(key) ?? value }
    static func number(_ key: String, default value: Double) -> Double { override(key).flatMap(Double.init) ?? value }

    private static func override(_ key: String) -> String? {
        #if DEBUG
        return UserDefaults.standard.string(forKey: "peekr.flag.\(key)")
        #else
        return nil
        #endif
    }
}

// Usage: let enabled = PeekrFlags.bool("new_checkout", default: remoteConfig["new_checkout"].boolValue)"""
}
