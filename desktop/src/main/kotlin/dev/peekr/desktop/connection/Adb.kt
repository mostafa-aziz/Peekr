package dev.peekr.desktop.connection

import java.io.File
import java.util.concurrent.TimeUnit

/** Thin wrapper around the `adb` executable. */
class Adb(val path: String) {

    fun run(vararg args: String): String {
        val process = ProcessBuilder(listOf(path) + args).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        if (!process.waitFor(15, TimeUnit.SECONDS)) process.destroy()
        return output
    }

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
