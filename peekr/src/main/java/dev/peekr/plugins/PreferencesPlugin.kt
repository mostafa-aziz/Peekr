package dev.peekr.plugins

import android.content.Context
import android.content.SharedPreferences
import dev.peekr.core.PeekrPlugin
import dev.peekr.core.PluginHost
import dev.peekr.protocol.Methods
import dev.peekr.protocol.PeekrProtocol
import dev.peekr.protocol.Plugins
import dev.peekr.protocol.PrefEdit
import dev.peekr.protocol.PrefEntry
import dev.peekr.protocol.PrefFile
import dev.peekr.protocol.PrefFileList
import dev.peekr.protocol.PrefType
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** Lists, live-watches and edits every SharedPreferences file of the app. */
internal class PreferencesPlugin(private val context: Context) : PeekrPlugin {
    override val id = Plugins.PREFERENCES

    @Volatile private var host: PluginHost? = null

    // SharedPreferences only keeps weak references to listeners, so hold them here.
    private val listeners = ConcurrentHashMap<String, SharedPreferences.OnSharedPreferenceChangeListener>()

    override fun onStart(host: PluginHost) {
        this.host = host
        fileNames().forEach(::watch)
    }

    override fun onStop() {
        listeners.forEach { (name, listener) -> prefs(name).unregisterOnSharedPreferenceChangeListener(listener) }
        listeners.clear()
    }

    override fun handle(method: String, payload: JsonElement): JsonElement = when (method) {
        Methods.PREFS_LIST -> {
            val files = fileNames().map { name -> watch(name); read(name) }
            PeekrProtocol.toPayload(PrefFileList(files))
        }
        Methods.PREFS_EDIT -> {
            edit(PeekrProtocol.fromPayload(payload))
            JsonNull
        }
        else -> super.handle(method, payload)
    }

    private fun fileNames(): List<String> {
        val dir = File(context.applicationInfo.dataDir, "shared_prefs")
        return dir.listFiles { f -> f.name.endsWith(".xml") }
            ?.map { it.name.removeSuffix(".xml") }
            ?.sorted()
            .orEmpty()
    }

    private fun prefs(name: String) = context.getSharedPreferences(name, Context.MODE_PRIVATE)

    private fun watch(name: String) {
        listeners.computeIfAbsent(name) {
            SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
                host?.broadcast(id, Methods.PREFS_FILE_CHANGED, PeekrProtocol.toPayload(read(name)))
            }.also { prefs(name).registerOnSharedPreferenceChangeListener(it) }
        }
    }

    private fun read(name: String): PrefFile {
        val entries = prefs(name).all.mapNotNull { (key, value) -> toEntry(key, value) }.sortedBy { it.key }
        return PrefFile(name, entries)
    }

    private fun toEntry(key: String, value: Any?): PrefEntry? = when (value) {
        is String -> PrefEntry(key, PrefType.STRING, value)
        is Int -> PrefEntry(key, PrefType.INT, value.toString())
        is Long -> PrefEntry(key, PrefType.LONG, value.toString())
        is Float -> PrefEntry(key, PrefType.FLOAT, value.toString())
        is Boolean -> PrefEntry(key, PrefType.BOOLEAN, value.toString())
        is Set<*> -> PrefEntry(
            key,
            PrefType.STRING_SET,
            PeekrProtocol.json.encodeToString(STRING_LIST, value.map { it.toString() }.sorted()),
        )
        else -> null
    }

    private fun edit(edit: PrefEdit) {
        watch(edit.file)
        val editor = prefs(edit.file).edit()
        val type = edit.type
        if (type == null) {
            editor.remove(edit.key)
        } else {
            val raw = requireNotNull(edit.value) { "A value is required" }
            when (type) {
                PrefType.STRING -> editor.putString(edit.key, raw)
                PrefType.INT -> editor.putInt(edit.key, raw.trim().toInt())
                PrefType.LONG -> editor.putLong(edit.key, raw.trim().toLong())
                PrefType.FLOAT -> editor.putFloat(edit.key, raw.trim().toFloat())
                PrefType.BOOLEAN -> editor.putBoolean(
                    edit.key,
                    raw.trim().toBooleanStrictOrNull() ?: throw IllegalArgumentException("Expected true or false"),
                )
                PrefType.STRING_SET -> editor.putStringSet(
                    edit.key,
                    PeekrProtocol.json.decodeFromString(STRING_LIST, raw).toSet(),
                )
            }
        }
        check(editor.commit()) { "Could not write ${edit.file}" }
    }

    companion object {
        private val STRING_LIST = ListSerializer(String.serializer())
    }
}
