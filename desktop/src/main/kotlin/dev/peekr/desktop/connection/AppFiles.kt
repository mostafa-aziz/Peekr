package dev.peekr.desktop.connection

import java.io.File
import java.nio.file.Files

/** A file or folder in an app's data folder. [path] is relative to that folder, with "/" separators. */
data class AppFile(
    val name: String,
    val path: String,
    val isDirectory: Boolean,
    val size: Long,
    /** "2026-12-02 14:52", as the platform reports it; null when unknown. */
    val modified: String?,
    /** For a symbolic link: where it points. */
    val linkTarget: String? = null,
)

/** Browse and change an app's private data folder: what the app itself can see. */
interface AppFiles {
    /** Where the folder is on the device or Mac, e.g. /data/data/com.example.app. */
    val rootLabel: String

    /** The contents of [path] ("" for the top), folders first. */
    fun list(path: String): List<AppFile>

    /** Up to [maxBytes] from the start of a file, for previews. */
    fun read(path: String, maxBytes: Int): ByteArray

    fun download(path: String, dest: File)

    /** Copies [source] into the folder [dirPath], replacing a file with the same name. */
    fun upload(source: File, dirPath: String)

    /** Deletes a file, or a folder with everything in it. */
    fun delete(path: String)
}

internal fun joinPath(dir: String, name: String) = if (dir.isEmpty()) name else "$dir/$name"

/**
 * An Android app's data folder (/data/data/<package>), through `run-as`, so it works for any debuggable
 * app with or without the SDK. Every command runs as the app, with exactly the app's own access.
 */
class AndroidAppFiles(private val adb: Adb, private val serial: String, private val pkg: String) : AppFiles {
    override val rootLabel = "/data/data/$pkg"

    private fun runAs(command: String) = adb.shell(serial, "run-as $pkg $command")

    override fun list(path: String): List<AppFile> {
        val out = runAs("ls -lA ${quote(path.ifEmpty { "." })}")
        problem(out)?.let { throw IllegalStateException(it) }
        return parseLs(out, path)
    }

    override fun read(path: String, maxBytes: Int): ByteArray {
        val tmp = Files.createTempFile("peekr-preview", null).toFile()
        try {
            check(adb.execOutToFile(serial, "run-as $pkg head -c $maxBytes ${quote(path)}", tmp)) { "Couldn't read $path" }
            return tmp.readBytes()
        } finally {
            tmp.delete()
        }
    }

    override fun download(path: String, dest: File) {
        check(adb.execOutToFile(serial, "run-as $pkg cat ${quote(path)}", dest)) { "Couldn't copy $path from the device" }
    }

    override fun upload(source: File, dirPath: String) {
        val target = joinPath(dirPath, source.name)
        // Streamed straight into the app's folder: `run-as` writes it as the app, so the app owns it.
        val out = adb.execIn(serial, "run-as $pkg sh -c ${quote("cat > ${quote(target)}")}", source.readBytes(), timeoutSeconds = 300)
        problem(out)?.let { throw IllegalStateException(it) }
        // Verify, since exec-in can't report the remote exit code.
        val size = list(dirPath).firstOrNull { it.name == source.name }?.size
        check(size == source.length()) { "The upload didn't complete (${size ?: 0} of ${source.length()} bytes arrived)" }
    }

    override fun delete(path: String) {
        require(path.isNotBlank() && path != "." && ".." !in path.split('/')) { "Won't delete the app's whole data folder" }
        val out = runAs("rm -rf ${quote(path)}")
        problem(out)?.let { throw IllegalStateException(it) }
    }

    private fun problem(out: String): String? = out.lines().firstOrNull {
        "No such file" in it || "Permission denied" in it || "not debuggable" in it || it.startsWith("run-as:")
    }?.trim()

    companion object {
        /** Single-quoted for the device shell. */
        internal fun quote(s: String) = "'" + s.replace("'", "'\\''") + "'"

        private val LS_LINE = Regex("""^([dlcbps-])[rwxsStT-]{9}\S*\s+\d+\s+\S+\s+\S+\s+(\d+)\s+(\d{4}-\d\d-\d\d \d\d:\d\d)\s+(.+)$""")

        /** Parses toybox `ls -lA` output (the "total" line and anything unexpected are skipped). */
        fun parseLs(out: String, dir: String): List<AppFile> = out.lines().mapNotNull { line ->
            val m = LS_LINE.matchEntire(line.trimEnd()) ?: return@mapNotNull null
            val (type, size, date, rest) = m.destructured
            val isLink = type == "l"
            val name = if (isLink) rest.substringBefore(" -> ") else rest
            if (name == "." || name == "..") return@mapNotNull null
            AppFile(
                name = name,
                path = joinPath(dir, name),
                isDirectory = type == "d",
                size = size.toLong(),
                modified = date,
                linkTarget = if (isLink) rest.substringAfter(" -> ", "").ifEmpty { null } else null,
            )
        }.sortedWith(compareBy<AppFile>({ !it.isDirectory }, { it.name.lowercase() }))
    }
}

/** An iOS Simulator app's data folder, which is an ordinary folder on this Mac. */
class SimulatorAppFiles(private val dataDir: () -> File?) : AppFiles {
    private fun root(): File = dataDir() ?: error("Couldn't find the app's data folder. Run the app once, then try again.")

    override val rootLabel: String get() = dataDir()?.absolutePath?.replace(System.getProperty("user.home"), "~") ?: "(not found)"

    private fun file(path: String): File {
        val root = root().canonicalFile
        val f = File(root, path).canonicalFile
        require(f.path == root.path || f.path.startsWith(root.path + File.separator)) { "Outside the app's data folder" }
        return f
    }

    override fun list(path: String): List<AppFile> {
        val dir = file(path)
        check(dir.isDirectory) { "No folder named $path" }
        val format = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm")
        return dir.listFiles().orEmpty().map { f ->
            val link = runCatching { Files.isSymbolicLink(f.toPath()) }.getOrDefault(false)
            AppFile(
                name = f.name,
                path = joinPath(path, f.name),
                isDirectory = f.isDirectory,
                size = if (f.isDirectory) 0 else f.length(),
                modified = format.format(f.lastModified()),
                linkTarget = if (link) runCatching { Files.readSymbolicLink(f.toPath()).toString() }.getOrNull() else null,
            )
        }.sortedWith(compareBy<AppFile>({ !it.isDirectory }, { it.name.lowercase() }))
    }

    override fun read(path: String, maxBytes: Int): ByteArray = file(path).inputStream().use { it.readNBytes(maxBytes) }

    override fun download(path: String, dest: File) {
        file(path).copyTo(dest, overwrite = true)
    }

    override fun upload(source: File, dirPath: String) {
        source.copyTo(File(file(dirPath), source.name), overwrite = true)
    }

    override fun delete(path: String) {
        val f = file(path)
        require(f != root().canonicalFile) { "Won't delete the app's whole data folder" }
        check(f.deleteRecursively()) { "Couldn't delete $path" }
    }
}
