package dev.peekr.desktop

import dev.peekr.desktop.connection.SimulatorLayoutInspector
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.test.Test

/**
 * Diagnostics for the iOS layout inspector, run by CI's ios-layout-probe job (PEEKR_IOS_PROBE=1, the
 * sample app running in a booted Simulator): tries the debugger in steps, each with its own time limit,
 * and prints what each one says and how long it took. Not a pass/fail test.
 */
class IosLayoutProbeTest {
    @Test
    fun probe() {
        if (System.getenv("PEEKR_IOS_PROBE") != "1") return println("Skipping (set PEEKR_IOS_PROBE=1 on a Mac)")
        val pid = ProcessBuilder("pgrep", "-n", "PeekrSampleIOS").start().inputStream.bufferedReader().readText().trim()
        println("App pid: $pid")
        val app = "[NSClassFromString(@\"UIApplication\") valueForKey:@\"sharedApplication\"]"
        val probes = listOf(
            "hello" to listOf("expr -l objc -O -- @\"hello\""),
            "app object" to listOf("expr -l objc -O -- $app"),
            "UIKit recursiveDescription" to listOf("expr -l objc -O -- [[$app valueForKey:@\"keyWindow\"] valueForKey:@\"recursiveDescription\"]"),
            "views only" to listOf("expr -l objc -O --timeout 30000000 -- ${SimulatorLayoutInspector.snippet(accessibilityElements = false)}"),
            "full, current thread" to listOf("expr -l objc -O --timeout 30000000 --try-all-threads false -- ${SimulatorLayoutInspector.snippet()}"),
            "full, all threads after 2 s" to listOf("expr -l objc -O --timeout 2000000 --try-all-threads true -- ${SimulatorLayoutInspector.snippet()}"),
        )
        for ((name, commands) in probes) {
            val args = mutableListOf("/usr/bin/script", "-q", "/dev/null", "/usr/bin/xcrun", "lldb", "--batch", "--no-lldbinit", "-p", pid, "-o", "thread select 1")
            commands.forEach { args += listOf("-o", it) }
            args += listOf("-o", "process detach")
            val start = System.currentTimeMillis()
            val out = File.createTempFile("probe", ".txt")
            val p = ProcessBuilder(args).redirectErrorStream(true).redirectOutput(out).start()
            val finished = p.waitFor(90, TimeUnit.SECONDS)
            if (!finished) p.destroyForcibly()
            val text = out.readText()
            val took = (System.currentTimeMillis() - start) / 1000.0
            println("\n===== $name: ${if (finished) "finished" else "TIMED OUT"} in ${took}s, ${text.length} chars")
            val interesting = text.lines().filterNot { it.trimStart().startsWith("0x") || it.contains("->  0x") }
            println(interesting.take(12).joinToString("\n"))
            if (interesting.size > 24) println("  …")
            println(interesting.takeLast(12).joinToString("\n"))
            if ("PEEKR-BEGIN" in text) println("  >>> snippet output: ${text.substringAfter("PEEKR-BEGIN").substringBefore("PEEKR-END").lines().size} lines")
            Thread.sleep(1_000)
        }
    }
}
