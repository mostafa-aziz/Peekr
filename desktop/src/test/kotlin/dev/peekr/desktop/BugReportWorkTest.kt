package dev.peekr.desktop

import dev.peekr.desktop.connection.Adb
import dev.peekr.desktop.connection.AndroidBackgroundWork
import dev.peekr.desktop.connection.AppConnection
import dev.peekr.desktop.connection.BackgroundTask
import dev.peekr.desktop.connection.DeviceManager
import dev.peekr.desktop.connection.WorkSpecInfo
import dev.peekr.desktop.report.BugReport
import dev.peekr.desktop.report.BugReports
import dev.peekr.desktop.report.ReportCall
import dev.peekr.desktop.report.ReportInfo
import dev.peekr.protocol.LogEntry
import dev.peekr.protocol.LogLevel
import dev.peekr.protocol.NetworkRequest
import dev.peekr.protocol.PeekrProtocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Bug report files and the Background work screen's data.
 * The file and parser tests always run; the device tests need PEEKR_E2E=1 and the sample app on an emulator:
 * PEEKR_E2E=1 ./gradlew :desktop:test --tests '*BugReportWorkTest*'
 */
class BugReportWorkTest {

    // ---- no device ----

    @Test
    fun reportRoundTripsThroughAFile() {
        val report = BugReport(
            info = ReportInfo(createdAt = 1L, peekrVersion = "test", appName = "Sample", packageName = "dev.peekr.sample",
                appVersion = "1.0 (1)", platform = "Android", device = "Pixel · Android 16 (API 36)", hasSdk = true, note = "Tapped pay, nothing happened"),
            logs = listOf(LogEntry(time = "12:00:00.000", pid = 1, tid = 1, level = LogLevel.ERROR, tag = "Pay", message = "boom")),
            network = listOf(ReportCall(NetworkRequest(id = "1", timestamp = 1L, method = "GET", url = "https://x.test/a", headers = emptyList()))),
            flagOverrides = mapOf("new_checkout" to "true"),
        )
        val file = File(Files.createTempDirectory("peekr-report-test").toFile(), "r.peekr")
        val png = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte())
        BugReports.write(file, report, png)
        val (read, screenshot) = BugReports.read(file)
        assertEquals(report, read)
        assertTrue(png.contentEquals(screenshot))

        // A file from a newer Peekr is refused with a clear message.
        BugReports.write(file, report.copy(info = report.info.copy(formatVersion = 99, peekrVersion = "9.9")), null)
        val error = assertFailsWith<IllegalArgumentException> { BugReports.read(file) }
        assertTrue("newer Peekr" in error.message.orEmpty())
        assertTrue(BugReports.defaultFileName("dev.peekr.sample").matches(Regex("""peekr-dev\.peekr\.sample-\d{8}-\d{4}\.peekr""")))
    }

    @Test
    fun parsesJobSchedulerDump() {
        val dump = """
            Registered 3 jobs:
              JOB androidx.work.systemjobscheduler:u0a227/0: b6b8169 #SyncWorker#@androidx.work.systemjobscheduler@dev.peekr.sample/androidx.work.impl.background.systemjob.SystemJobService
                Source: uid=u0a227 user=0 pkg=dev.peekr.sample
                JobInfo:
                  Service: dev.peekr.sample/androidx.work.impl.background.systemjob.SystemJobService
                  Minimum latency: +59m59s972ms
                Required constraints: TIMING_DELAY CONNECTIVITY FLEXIBILITY [0x90200000]
                Unsatisfied constraints: TIMING_DELAY [0x80000000]
                Run time: earliest=+59m52s780ms, latest=none, original latest=none
                Ready: false (job=false user=true)
              JOB #u0a227/42: 5e42cb dev.peekr.sample/.CleanupService
                JobInfo:
                  Service: dev.peekr.sample/.CleanupService
                  PERIODIC: interval=+1d0h0m0s0ms flex=+1d0h0m0s0ms
                Required constraints: CHARGING IDLE [0x5]
                Unsatisfied constraints: CHARGING DEVICE_NOT_DOZING [0x2000001]
                Run time: earliest=none, latest=+1d0h0m0s0ms
                Ready: true (job=true)
              JOB #1000/808: 5e42cb android/com.android.server.MountServiceIdler
                JobInfo:
                  Service: android/com.android.server.MountServiceIdler

            Pending queue:
        """.trimIndent()
        val jobs = AndroidBackgroundWork.parseJobs(dump, "dev.peekr.sample")
        assertEquals(2, jobs.size)
        val sync = jobs[0]
        assertEquals("androidx.work.systemjobscheduler", sync.namespace)
        assertEquals(0, sync.id)
        assertEquals(listOf("Delay", "Network"), sync.required)
        assertEquals(listOf("Delay"), sync.waitingFor)
        assertEquals("in 59m 52s", sync.earliest)
        assertTrue(!sync.ready)
        val cleanup = jobs[1]
        assertNull(cleanup.namespace)
        assertEquals(42, cleanup.id)
        assertEquals("dev.peekr.sample.CleanupService", cleanup.service)
        assertEquals("every 1d", cleanup.periodic)
        assertEquals(listOf("Charging", "Doze to end"), cleanup.waitingFor)
        assertNull(cleanup.earliest)
        assertEquals("CleanupService", BackgroundTask(null, cleanup).name)
        assertEquals("Ready", BackgroundTask(null, cleanup).state)
    }

    // ---- device ----

    private val e2e = System.getenv("PEEKR_E2E") == "1"
    private val adb by lazy { assertNotNull(Adb.locate(), "adb not found") }
    private val serial by lazy { adb.devices().first() }
    private val pkg = "dev.peekr.sample"

    @Test
    fun backgroundWorkAndBugReportOnDevice() = runBlocking {
        if (!e2e) return@runBlocking println("Skipping (set PEEKR_E2E=1)")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        adb.shell(serial, "am force-stop $pkg")
        adb.shell(serial, "am start -W -n $pkg/.MainActivity")
        Thread.sleep(2_500)
        val local = assertNotNull(adb.forward(serial, PeekrProtocol.DEFAULT_PORT))
        val client = OkHttpClient.Builder().readTimeout(0, TimeUnit.MILLISECONDS).build()
        val conn = AppConnection("e2e", serial, PeekrProtocol.DEFAULT_PORT, local, client, scope)
        assertTrue(conn.connectAndAwaitHello(5_000), "No hello from the app")
        try {
            // Background work: the sample schedules a periodic "sync" and a delayed "upload".
            val work = AndroidBackgroundWork(adb, serial, pkg, conn)
            suspend fun find(worker: String, pending: Boolean = true): BackgroundTask? =
                work.load().firstOrNull { it.name == worker && (!pending || !it.finished) }
            val tasks = work.load()
            tasks.forEach { println("Task: ${it.name} ${it.state} ${it.schedule} needs=${it.constraints} waiting=${it.job?.waitingFor} job=${it.job?.id}") }
            val sync = assertNotNull(find("SyncWorker"), "periodic sync work not found")
            assertEquals("every 1h", sync.schedule)
            assertEquals(listOf("Network"), sync.constraints)
            val upload = assertNotNull(find("UploadWorker"), "upload work not found")
            assertEquals(listOf("Charging"), upload.constraints)
            assertEquals(listOf("upload"), upload.work?.uniqueNames)
            assertTrue(upload.canRun, "upload should have a JobScheduler job to trigger")
            assertTrue("Delay" in upload.job!!.waitingFor, "upload waits a day: ${upload.job.waitingFor}")

            // Run now: the worker runs although its delay and charging constraint aren't met.
            adb.run("-s", serial, "logcat", "-c")
            work.runNow(upload)
            waitFor("UploadWorker to run") { "UploadWorker ran" in adb.run("-s", serial, "logcat", "-d", "-s", "PeekrSample:I") }
            waitFor("upload to be marked succeeded") {
                runBlocking { work.load().any { it.work?.id == upload.work!!.id && it.work.state == WorkSpecInfo.State.SUCCEEDED } }
            }

            // Cancel: through the SDK for WorkManager; refused without it.
            assertFailsWith<IllegalStateException> { AndroidBackgroundWork(adb, serial, pkg, null).cancel(sync) }
            work.cancel(sync)
            waitFor("sync to be cancelled") {
                runBlocking { work.load().any { it.work?.id == sync.work!!.id && it.work.state == WorkSpecInfo.State.CANCELLED } }
            }
            println("Background work: run now and cancel OK")

            // Bug report from the live app, saved and opened again.
            adb.shell(serial, "input tap 540 857") // Write preferences (an earlier test may have cleared them)
            adb.shell(serial, "input tap 540 351") // GET request, so there's a network call
            waitFor("a network call") { conn.network.value.isNotEmpty() }
            val manager = DeviceManager(scope)
            val (report, screenshot) = BugReports.capture(conn, manager, "Upload never finishes", "test")
            println("Report: ${report.info}, ${report.logs.size} logs, ${report.network.size} calls, ${report.prefs.size} pref files, screenshot ${screenshot?.size} bytes")
            assertTrue(report.info.device.contains("Android"), report.info.device)
            assertEquals("1.0", report.info.appVersion)
            assertTrue(report.logs.isNotEmpty())
            assertTrue(report.network.isNotEmpty())
            assertTrue(report.prefs.isNotEmpty())
            assertNotNull(screenshot)
            assertTrue(screenshot.size > 1_000 && screenshot[1] == 'P'.code.toByte(), "screenshot should be a PNG")

            val file = File(Files.createTempDirectory("peekr-report").toFile(), BugReports.defaultFileName(pkg))
            BugReports.write(file, report, screenshot)
            val opened = manager.openReport(file)
            assertEquals(listOf(opened), manager.reports.value)
            assertEquals(report.logs.size, opened.logs.value.size)
            assertEquals(report.network.size, opened.network.value.size)
            assertTrue(opened.prefs.value.flatMap { it.entries }.all { it.readOnly })
            assertEquals("Upload never finishes", opened.report.info.note)
            assertEquals(opened, manager.openReport(file), "opening the same file again reuses it")
            manager.closeReport(opened)
            assertTrue(manager.reports.value.isEmpty())

            // Adb-only device info: app version from dumpsys package.
            assertEquals("1.0 (1)", manager.appVersion(dev.peekr.desktop.connection.AdbAppSession(adb, serial, pkg, "x", scope)))
        } finally {
            conn.close()
            scope.cancel()
            // Leave the sample with its work scheduled again for later runs.
            adb.shell(serial, "am force-stop $pkg")
            adb.shell(serial, "am start -W -n $pkg/.MainActivity")
        }
    }

    private suspend fun waitFor(what: String, timeoutMs: Long = 20_000, condition: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (condition()) return
            delay(500)
        }
        error("Timed out waiting for $what")
    }
}
