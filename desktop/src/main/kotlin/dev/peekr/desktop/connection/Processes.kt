package dev.peekr.desktop.connection

import java.util.concurrent.TimeUnit

/**
 * Runs a command and returns its combined output, **never waiting longer than [timeoutSeconds]**.
 *
 * Output is read on a separate thread: reading it on the calling thread would block until the
 * command exits, so a command that never exits (e.g. `am start -W` stuck waiting for an activity)
 * would hang Peekr no matter what timeout was set.
 */
internal fun runCommand(command: List<String>, timeoutSeconds: Long, input: ByteArray? = null): String {
    val process = ProcessBuilder(command).redirectErrorStream(true).start()
    val output = StringBuilder()
    val reader = Thread({
        runCatching { process.inputStream.bufferedReader().use { r -> r.readText().let { synchronized(output) { output.append(it) } } } }
    }, "peekr-command-output").apply { isDaemon = true; start() }

    if (input != null) runCatching { process.outputStream.use { it.write(input) } } else runCatching { process.outputStream.close() }

    if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) process.destroyForcibly()
    reader.join(2_000)
    return synchronized(output) { output.toString() }
}
