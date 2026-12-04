package dev.peekr.desktop.connection

import java.io.File
import java.util.concurrent.TimeUnit

/** Thin wrapper around the `adb` executable. */
class Adb(val path: String) {

    fun run(vararg args: String): String = runCommand(listOf(path) + args, timeoutSeconds = 15)

    /** Serials of devices in the `device` state (ignores offline/unauthorized). */
    fun devices(): List<String> = run("devices").lines().mapNotNull { line ->
        val parts = line.split('\t')
        if (parts.size >= 2 && parts[1].trim() == "device") parts[0].trim() else null
    }

    /** Forwards a free local port to [devicePort] on the device; returns the local port. */
    fun forward(serial: String, devicePort: Int): Int? =
        run("-s", serial, "forward", "tcp:0", "tcp:$devicePort").lines()
            .map { it.trim() }
            .lastOrNull { it.isNotEmpty() }
            ?.toIntOrNull()

    fun removeForward(serial: String, localPort: Int) {
        runCatching { run("-s", serial, "forward", "--remove", "tcp:$localPort") }
    }

    fun shell(serial: String, command: String): String = run("-s", serial, "shell", command)

    /** Runs [command] on the device and writes its raw stdout to [dest] (binary-safe). Returns true on success. */
    fun execOutToFile(serial: String, command: String, dest: File): Boolean {
        val process = ProcessBuilder(path, "-s", serial, "exec-out", command)
            .redirectOutput(dest)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start()
        if (!process.waitFor(120, TimeUnit.SECONDS)) {
            process.destroy()
            return false
        }
        return process.exitValue() == 0
    }

    /** Copies a file from the device (e.g. an app's APK); allows up to two minutes for big files. */
    fun pull(serial: String, remote: String, local: File): Boolean {
        val out = runCommand(listOf(path, "-s", serial, "pull", remote, local.absolutePath), timeoutSeconds = 120)
        return local.isFile && local.length() > 0 && "error" !in out.lowercase()
    }

    /** Runs [command] on the device with [input] as its stdin; returns its output. */
    fun execIn(serial: String, command: String, input: ByteArray, timeoutSeconds: Long = 30): String =
        runCommand(listOf(path, "-s", serial, "exec-in", command), timeoutSeconds = timeoutSeconds, input = input)

    /** Starts a long-running adb command (e.g. logcat) whose output the caller streams. */
    fun start(vararg args: String): Process =
        ProcessBuilder(listOf(path) + args).redirectErrorStream(true).start()

    companion object {
        fun locate(): Adb? {
            val exe = if (System.getProperty("os.name").lowercase().contains("win")) "adb.exe" else "adb"
            val home = System.getProperty("user.home")
            val sdkRoots = listOfNotNull(
                System.getenv("ANDROID_HOME"),
                System.getenv("ANDROID_SDK_ROOT"),
                System.getenv("LOCALAPPDATA")?.let { "$it/Android/Sdk" },
                "$home/Library/Android/sdk",
                "$home/Android/Sdk",
            )
            sdkRoots.map { File(it, "platform-tools/$exe") }.firstOrNull { it.isFile }?.let { return Adb(it.absolutePath) }

            return System.getenv("PATH").orEmpty().split(File.pathSeparator)
                .map { File(it, exe) }
                .firstOrNull { it.isFile }
                ?.let { Adb(it.absolutePath) }
        }
    }
}
