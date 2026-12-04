package dev.peekr.desktop

import dev.peekr.desktop.connection.DeviceManager
import dev.peekr.desktop.flags.FlagOverrides
import dev.peekr.protocol.FlagDefinition
import dev.peekr.protocol.FlagType
import dev.peekr.desktop.connection.Simctl
import dev.peekr.desktop.connection.SimulatorAppSession
import dev.peekr.desktop.connection.SimulatorAppActions
import dev.peekr.desktop.connection.SimulatorControls
import kotlinx.serialization.json.jsonObject
import dev.peekr.protocol.PrefEdit
import dev.peekr.protocol.PrefType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * iOS Simulator support against ios-sample (bundle dev.peekr.sample.ios) on a booted Simulator.
 * Run on a Mac with: PEEKR_IOS_E2E=1 ./gradlew :desktop:test --tests '*SimulatorModeTest*'
 * (CI does this in .github/workflows/ios.yml.)
 */
class SimulatorModeTest {
    private val bundle = "dev.peekr.sample.ios"

    @Test
    fun simulatorFeatures() = runBlocking {
        if (System.getenv("PEEKR_IOS_E2E") != "1") {
            println("Skipping iOS Simulator test (set PEEKR_IOS_E2E=1 on a Mac)")
            return@runBlocking
        }
        val simctl = assertNotNull(Simctl.locate(), "xcrun simctl not available")
        val sim = assertNotNull(simctl.bootedSimulators().firstOrNull(), "no booted Simulator")
        println("Simulator: ${sim.label} (${sim.udid})")
        val app = assertNotNull(simctl.userApps(sim.udid).firstOrNull { it.bundleId == bundle }, "sample app not installed")
        println("App: ${app.displayName}, executable ${app.executable}, data ${app.dataContainer}")

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val session = SimulatorAppSession(simctl, sim, app, scope).also { it.start() }
        try {
            delay(3_000) // let the log stream attach before launching
            println(simctl.run("launch", sim.udid, bundle).trim())
            waitFor("launch log line", 60_000) { session.logs.value.any { "Peekr sample launched" in it.message } }
            session.logs.value.takeLast(5).forEach { println("Log: ${it.level} ${it.tag}: ${it.message}") }

            val dbs = session.listDatabases().databases
            println("Databases: ${dbs.map { "${it.name} ${it.tables}" }}")
            val notes = assertNotNull(dbs.firstOrNull { it.name.endsWith("notes.sqlite") }, "notes.sqlite not found")
            assertTrue("notes" in notes.tables)
            val inserted = session.query(notes.name, "INSERT INTO notes (title, created_at) VALUES ('From Peekr', 0)")
            assertEquals(1, inserted.rowsAffected)
            val rows = session.query(notes.name, "SELECT title FROM notes ORDER BY id DESC LIMIT 1")
            println("Last row after write: ${rows.rows}")
            assertEquals("From Peekr", rows.rows.single().single())

            session.refreshPrefs()
            val prefs = assertNotNull(session.prefs.value.firstOrNull()).entries
            println("Prefs: ${prefs.joinToString { "${it.key}=${it.value}${if (it.readOnly) " (ro)" else ""}" }}")
            assertEquals("peekr_ios", prefs.first { it.key == "username" }.value)
            assertTrue(prefs.first { it.key == "tags" }.readOnly, "arrays should be read-only")
            session.editPref(PrefEdit(bundle, "launchCount", PrefType.INT, "42"))
            assertEquals("42", session.prefs.value.first().entries.first { it.key == "launchCount" }.value)

            // Feature flag override: written to the app's UserDefaults, read by its PeekrFlags helper.
            val iosFlags = FlagOverrides(session)
            iosFlags.set(FlagDefinition("new_onboarding", FlagType.BOOLEAN, "false"), "true")
            assertEquals("true", iosFlags.current()["new_onboarding"])
            SimulatorAppActions(simctl, sim.udid, bundle, session::dataDir).restart()
            waitFor("flag override in the app's log", 60_000) { session.logs.value.any { "new_onboarding=true" in it.message } }
            iosFlags.clear("new_onboarding")
            assertTrue("new_onboarding" !in iosFlags.current())
            println("iOS feature flag override: OK")

            // Live appearance: editing darkMode/fontScale restyles the running app (no restart).
            delay(3_000) // the flag test above relaunched the app
            session.refreshPrefs()
            val dark = session.prefs.value.firstOrNull()?.entries?.firstOrNull { it.key == "darkMode" }?.value == "true"
            suspend fun editAndExpect(edit: PrefEdit, expected: String): Int {
                val from = session.logs.value.size
                session.editPref(edit)
                waitFor("the app to log '$expected'", 30_000) { session.logs.value.drop(from).any { expected in it.message } }
                return session.logs.value.drop(from).first { expected in it.message }.pid
            }
            val pidAfterDark = editAndExpect(PrefEdit(bundle, "darkMode", PrefType.BOOLEAN, (!dark).toString()), "Appearance: dark=${!dark}")
            val pidAfterScale = editAndExpect(PrefEdit(bundle, "fontScale", PrefType.FLOAT, "1.3"), "fontScale=1.3")
            assertEquals(pidAfterDark, pidAfterScale, "the app must not restart between edits")
            println("iOS live appearance: dark -> ${!dark}, fontScale -> 1.3 in pid $pidAfterScale")

            val controls = SimulatorControls(simctl, sim)
            val before = controls.read()
            println("Simulator state: $before")
            controls.setDarkMode(before.darkMode != true)
            assertEquals(before.darkMode != true, controls.read().darkMode)
            controls.setDarkMode(before.darkMode == true)
            controls.setContentSize("extra-large")
            assertEquals("extra-large", controls.read().contentSize)
            before.contentSize?.let(controls::setContentSize)
            controls.setCleanStatusBar(true)
            controls.setCleanStatusBar(false)
            controls.setLocation(52.3676 to 4.9041)
            controls.setLocation(null)
            controls.sendPush(bundle, SimulatorControls.DEFAULT_PUSH)
            println("Toggles, location and push: OK")

            println(simctl.run("terminate", sim.udid, bundle).trim())
            println(simctl.run("launch", sim.udid, bundle, "-crash").trim())
            waitFor("crash report", 90_000) { runBlocking { session.listCrashes().crashes.isNotEmpty() } }
            val crash = session.listCrashes().crashes.first()
            println("Crash: ${crash.title}\n${crash.stackTrace.lines().take(8).joinToString("\n")}")
            assertTrue(crash.title.contains("Sample.crash()"), "crash title should point at the app's code: ${crash.title}")
            // One-off diagnostics: which top-level fields the Simulator's .ips reports contain.
            java.io.File(System.getProperty("user.home"), "Library/Logs/DiagnosticReports").walkTopDown().maxDepth(2)
                .filter { it.extension == "ips" && it.readText().contains(bundle) }.maxByOrNull { it.lastModified() }?.let { f ->
                    val body = kotlinx.serialization.json.Json.parseToJsonElement(f.readText().substringAfter('\n')).jsonObject
                    println("ips keys: ${body.keys}")
                    listOf("asi", "termination", "exception", "crashInfo", "lastExceptionBacktrace").forEach { k ->
                        body[k]?.let { println("ips $k: ${it.toString().take(400)}") }
                    }
                }

            // App controls and screen recording.
            val actions = SimulatorAppActions(simctl, sim.udid, bundle, session::dataDir)
            actions.restart()
            waitFor("app running after restart", 30_000) { bundle in simctl.runningBundleIds(sim.udid) }
            actions.setPermission("photos", true)
            actions.setPermission("photos", false)
            actions.resetPermissions()

            // Performance: the app is a Mac process, so ps sees it. Revoking a permission above
            // terminates the app (iOS does that), so launch it again first.
            actions.restart()
            waitFor("app running before sampling", 30_000) { bundle in simctl.runningBundleIds(sim.udid) }
            val perf = dev.peekr.desktop.connection.SimulatorPerformance(sim.udid, app.executable)
            var found = perf.sample()
            repeat(10) { if (found == null) { delay(1_000); found = perf.sample() } }
            if (found == null) {
                println("No ps match for ${app.executable}; processes mentioning the Simulator:")
                println(dev.peekr.desktop.connection.runCommand(listOf("ps", "-Ax", "-o", "pid=,command="), 10).lines().filter { sim.udid in it }.joinToString("\n"))
            }
            val sample = assertNotNull(found, "no performance sample for a running app")
            println("Performance: $sample")
            assertTrue(sample.memoryMb!! > 1)

            // Layout inspector (through the debugger), accessibility check, links and files.
            actions.restart()
            waitFor("app running before inspecting", 30_000) { bundle in simctl.runningBundleIds(sim.udid) }
            delay(3_000)
            val layout = dev.peekr.desktop.connection.SimulatorLayoutInspector(simctl, sim.udid, bundle, app.executable).capture()
            println("iOS layout: ${layout.nodes.size} nodes, scale ${layout.densityDpi / 160.0}, screenshot ${layout.screenshotPng?.size} B")
            layout.nodes.filter { it.text != null || it.contentDescription != null }.take(25)
                .forEach { println("  ${it.shortClass} text=${it.text} label=${it.contentDescription} ${it.bounds} ${it.states}") }
            assertTrue(layout.nodes.size > 5, "the view tree")
            assertTrue(layout.nodes.any { (it.text ?: it.contentDescription).orEmpty().contains("Write logs") }, "SwiftUI's \"Write logs\" button")
            val issues = dev.peekr.desktop.connection.AccessibilityAudit.audit(layout, minTargetDp = 44)
            println("iOS accessibility: ${issues.size} issues: ${issues.take(5).map { it.kind.name + " " + it.node.shortClass }}")
            val launcher = dev.peekr.desktop.connection.SimulatorAppLauncher(simctl, sim.udid, bundle)
            assertEquals(listOf("peekrsample://"), launcher.declaredLinks())
            launcher.openLink("peekrsample://hello", onlyThisApp = true)
            val files = dev.peekr.desktop.connection.SimulatorAppFiles(session::dataDir)
            println("iOS files: ${files.list("").map { it.name }}")
            assertTrue(files.list("").any { it.name == "Library" && it.isDirectory })
            println("iOS layout inspector, links and files: OK")

            // Per-app language (relaunches the app) and a test push.
            actions.setAppLanguage("fr")
            assertEquals("fr", actions.appLanguage())
            waitFor("app running after language change", 30_000) { bundle in simctl.runningBundleIds(sim.udid) }
            actions.setAppLanguage(null)
            assertEquals(null, actions.appLanguage())
            actions.sendPush(SimulatorControls.PUSH_TEMPLATES.first().second)
            SimulatorControls(simctl, sim).setLocation(52.3676 to 4.9041)
            println("Language, push and location: OK")

            val recorder = SimulatorControls(simctl, sim)
            recorder.startRecording()
            delay(3_000)
            val video = recorder.stopRecording()
            println("Recording: ${video.name} ${video.length()} bytes")
            assertTrue(video.length() > 1_000)
            video.delete()
            actions.clearData()
            session.refreshPrefs()
            assertTrue(session.prefs.value.firstOrNull()?.entries.orEmpty().none { it.key == "username" }, "prefs should be gone after clear data")
            assertTrue(session.listDatabases().databases.isEmpty(), "databases should be gone after clear data")
            println("App controls (restart, permissions, clear data) and recording: OK")

            // Reinstall: iOS gives the app a new data folder; this session must find it again.
            val appBundle = java.io.File("../ios-sample/build/Build/Products/Debug-iphonesimulator/PeekrSampleIOS.app")
            check(appBundle.isDirectory) { "Sample app build not found at ${appBundle.absolutePath}" }
            val oldDir = session.dataDir()
            println(simctl.run("uninstall", sim.udid, bundle).trim())
            println(simctl.run("install", sim.udid, appBundle.absolutePath, timeoutSeconds = 180).trim())
            println(simctl.run("launch", sim.udid, bundle).trim())
            waitFor("databases in the new data folder", 60_000) { runBlocking { session.listDatabases().databases.isNotEmpty() } }
            val newDir = session.dataDir()
            println("Reinstall: data folder ${oldDir?.name} -> ${newDir?.name}")
            assertTrue(newDir != null && newDir != oldDir, "the session should follow the app to its new data folder")
            session.refreshPrefs()
            assertTrue(session.prefs.value.firstOrNull()?.entries.orEmpty().any { it.key == "username" }, "prefs readable after reinstall")
        } finally {
            session.close()
        }

        val manager = DeviceManager(scope).also { it.start() }
        try {
            waitFor("discovery", 30_000) { manager.targets.value.any { it is SimulatorAppSession && it.packageName == bundle } }
            println("Discovered: ${manager.devices.value} / ${manager.targets.value.filterIsInstance<SimulatorAppSession>().map { it.title.value }}")

            // Bug report: Simulator screenshot, app version and device; no background work on iOS.
            val target = manager.targets.value.first { it is SimulatorAppSession && it.packageName == bundle }
            val (report, png) = dev.peekr.desktop.report.BugReports.capture(target, manager, "iOS report", "test")
            println("iOS report: ${report.info}, ${report.logs.size} logs, screenshot ${png?.size} bytes")
            assertEquals("iOS Simulator", report.info.platform)
            assertNotNull(report.info.appVersion, "app version from Info.plist")
            assertTrue(png != null && png.size > 1_000, "Simulator screenshot")
            assertEquals(null, manager.backgroundWork(target))
        } finally {
            manager.shutdown()
            scope.cancel()
        }
    }

    private suspend fun waitFor(what: String, timeoutMs: Long, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (condition()) return
            delay(500)
        }
        fail("Timed out waiting for $what")
    }
}
