package dev.peekr.desktop.connection

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipFile

/** A screen (activity) declared in an app's manifest. */
data class AppScreen(
    /** Full class name, e.g. dev.peekr.sample.DetailsActivity. */
    val name: String,
    /** Whether other apps (and adb) may open it. */
    val exported: Boolean,
    /** Whether it's the screen the launcher icon opens. */
    val launcher: Boolean,
) {
    val shortName: String get() = name.substringAfterLast('.')
}

/** What Peekr reads from an app's AndroidManifest.xml: its screens and the deep links it handles. */
data class AppManifest(
    val packageName: String,
    val screens: List<AppScreen>,
    /** Link prefixes from VIEW intent filters, e.g. "peekrsample://details" or "https://example.com/item". */
    val deepLinks: List<String>,
)

/**
 * Reads the compiled (binary XML) AndroidManifest.xml inside an APK, without any Android tools.
 * The format: a series of chunks — a string pool, then start/end element events whose attributes point
 * into the pool or carry typed values (booleans, references).
 */
object ApkManifest {

    fun read(apk: File): AppManifest = ZipFile(apk).use { zip ->
        val entry = zip.getEntry("AndroidManifest.xml") ?: error("No AndroidManifest.xml in ${apk.name}")
        parse(zip.getInputStream(entry).readBytes())
    }

    fun parse(bytes: ByteArray): AppManifest {
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        require(buf.getShort(0).toInt() == 0x0003) { "Not a binary XML file" }
        var strings = emptyList<String>()

        var pkg = ""
        val screens = mutableListOf<AppScreen>()
        val links = linkedSetOf<String>()
        // State while inside an <activity>/<activity-alias> and its <intent-filter>s.
        var activity: String? = null
        var exported: Boolean? = null
        var hasFilter = false
        var launcher = false
        var filterIsView = false
        var filterIsMain = false
        var filterIsLauncherCat = false
        val filterSchemes = mutableListOf<String>()
        val filterHosts = mutableListOf<String>()
        val filterPaths = mutableListOf<String>()

        var pos = buf.getShort(2).toInt() and 0xFFFF // past the file header
        while (pos + 8 <= bytes.size) {
            val type = buf.getShort(pos).toInt() and 0xFFFF
            val headerSize = buf.getShort(pos + 2).toInt() and 0xFFFF
            val size = buf.getInt(pos + 4)
            if (size <= 0) break
            when (type) {
                0x0001 -> strings = stringPool(buf, pos)
                0x0102 -> { // start element
                    val ext = pos + headerSize
                    val name = strings.getOrNull(buf.getInt(ext + 4)) ?: ""
                    val attrStart = buf.getShort(ext + 8).toInt() and 0xFFFF
                    val attrSize = buf.getShort(ext + 10).toInt() and 0xFFFF
                    val attrCount = buf.getShort(ext + 12).toInt() and 0xFFFF
                    val attrs = HashMap<String, Any?>()
                    for (i in 0 until attrCount) {
                        val a = ext + attrStart + i * attrSize
                        val attrName = strings.getOrNull(buf.getInt(a + 4)) ?: continue
                        val raw = buf.getInt(a + 8)
                        val dataType = bytes[a + 15].toInt() and 0xFF
                        val data = buf.getInt(a + 16)
                        attrs[attrName] = when {
                            raw != -1 -> strings.getOrNull(raw)
                            dataType == 0x12 -> data != 0 // boolean
                            dataType == 0x03 -> strings.getOrNull(data)
                            else -> data
                        }
                    }
                    when (name) {
                        "manifest" -> pkg = attrs["package"] as? String ?: ""
                        "activity", "activity-alias" -> {
                            activity = qualify(attrs["name"] as? String ?: "", pkg)
                            exported = attrs["exported"] as? Boolean
                            hasFilter = false
                            launcher = false
                        }
                        "intent-filter" -> if (activity != null) {
                            hasFilter = true
                            filterIsView = false; filterIsMain = false; filterIsLauncherCat = false
                            filterSchemes.clear(); filterHosts.clear(); filterPaths.clear()
                        }
                        "action" -> when (attrs["name"]) {
                            "android.intent.action.VIEW" -> filterIsView = true
                            "android.intent.action.MAIN" -> filterIsMain = true
                        }
                        "category" -> if (attrs["name"] == "android.intent.category.LAUNCHER") filterIsLauncherCat = true
                        "data" -> {
                            (attrs["scheme"] as? String)?.let(filterSchemes::add)
                            (attrs["host"] as? String)?.let(filterHosts::add)
                            listOf("path", "pathPrefix", "pathPattern").firstNotNullOfOrNull { attrs[it] as? String }?.let(filterPaths::add)
                        }
                    }
                }
                0x0103 -> { // end element
                    val ext = pos + headerSize
                    when (strings.getOrNull(buf.getInt(ext + 4))) {
                        "intent-filter" -> {
                            if (filterIsMain && filterIsLauncherCat) launcher = true
                            if (filterIsView) {
                                for (scheme in filterSchemes.ifEmpty { listOf("") }) {
                                    if (scheme.isEmpty()) continue
                                    for (host in filterHosts.ifEmpty { listOf("") }) {
                                        if ('*' in host) continue // a wildcard host can't be opened as is
                                        val base = if (host.isEmpty()) "$scheme:" else "$scheme://$host"
                                        if (filterPaths.isEmpty()) links += base else filterPaths.forEach { links += base + it.replace(".*", "") }
                                    }
                                }
                            }
                        }
                        "activity", "activity-alias" -> activity?.let {
                            // Without an explicit android:exported, an activity with intent filters is exported.
                            screens += AppScreen(it, exported ?: hasFilter, launcher)
                            activity = null
                        }
                    }
                }
            }
            pos += size
        }
        return AppManifest(pkg, screens.distinctBy { it.name }.sortedWith(compareBy({ !it.launcher }, { !it.exported }, { it.shortName })), links.toList())
    }

    private fun qualify(name: String, pkg: String) = when {
        name.startsWith(".") -> pkg + name
        '.' !in name -> "$pkg.$name"
        else -> name
    }

    /** The strings of a string-pool chunk at [chunk], in UTF-8 or UTF-16. */
    private fun stringPool(buf: ByteBuffer, chunk: Int): List<String> {
        val count = buf.getInt(chunk + 8)
        val utf8 = buf.getInt(chunk + 16) and 0x100 != 0
        val stringsStart = buf.getInt(chunk + 20)
        val headerSize = buf.getShort(chunk + 2).toInt() and 0xFFFF
        return List(count) { i ->
            val at = chunk + stringsStart + buf.getInt(chunk + headerSize + i * 4)
            if (utf8) {
                var p = at
                // UTF-16 length, then UTF-8 byte length; each one or two bytes.
                p += if (buf.get(p).toInt() and 0x80 != 0) 2 else 1
                val len = if (buf.get(p).toInt() and 0x80 != 0) {
                    ((buf.get(p).toInt() and 0x7F) shl 8) or (buf.get(p + 1).toInt() and 0xFF).also { p += 2 }
                } else {
                    (buf.get(p).toInt() and 0xFF).also { p += 1 }
                }
                String(buf.array(), p, len, Charsets.UTF_8)
            } else {
                var p = at
                var len = buf.getShort(p).toInt() and 0xFFFF
                p += 2
                if (len and 0x8000 != 0) {
                    len = ((len and 0x7FFF) shl 16) or (buf.getShort(p).toInt() and 0xFFFF)
                    p += 2
                }
                String(CharArray(len) { buf.getChar(p + it * 2) })
            }
        }
    }
}
