package dev.peekr.desktop

import dev.peekr.desktop.connection.A11yIssue
import dev.peekr.desktop.connection.AccessibilityAudit
import dev.peekr.desktop.connection.Adb
import dev.peekr.desktop.connection.AndroidLayoutInspector
import dev.peekr.desktop.connection.LayoutSnapshot
import kotlinx.coroutines.runBlocking
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The accessibility check. Unit tests always run; the device test needs PEEKR_E2E=1 and an emulator. */
class AccessibilityAuditTest {

    /** A 1080×2400 screen with two "texts": dark on white (fine) and light grey on white (poor). */
    private fun screenshot(): ByteArray {
        val img = BufferedImage(1080, 2400, BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        g.color = Color.WHITE; g.fillRect(0, 0, 1080, 2400)
        g.color = Color(0x212121); for (x in 120 until 900 step 30) g.fillRect(x, 230, 18, 40)   // good text
        g.color = Color(0xBDBDBD); for (x in 120 until 900 step 30) g.fillRect(x, 430, 18, 40)   // faint text
        g.dispose()
        return ByteArrayOutputStream().also { ImageIO.write(img, "png", it) }.toByteArray()
    }

    private val dump = """
        <hierarchy rotation="0"><node class="android.widget.FrameLayout" package="p" bounds="[0,0][1080,2400]">
          <node class="android.widget.TextView" package="p" text="Readable" bounds="[100,200][1000,300]"/>
          <node class="android.widget.TextView" package="p" text="Faint" bounds="[100,400][1000,500]"/>
          <node class="android.widget.ImageButton" package="p" clickable="true" bounds="[100,600][160,660]"/>
          <node class="android.widget.Button" package="p" clickable="true" text="Big enough" bounds="[100,800][1000,926]"/>
          <node class="android.widget.FrameLayout" package="p" clickable="true" bounds="[100,1000][1000,1200]">
            <node class="android.widget.TextView" package="p" text="Label inside" bounds="[120,1020][900,1180]"/>
          </node>
          <node class="android.widget.CheckBox" package="p" checkable="true" enabled="false" bounds="[100,1300][130,1330]"/>
        </node></hierarchy>
    """.trimIndent()

    @Test
    fun findsMissingLabelsSmallTargetsAndLowContrast() {
        val snap = LayoutSnapshot(AndroidLayoutInspector.parse(dump), screenshot(), densityDpi = 420, capturedAt = 0)
        val issues = AccessibilityAudit.audit(snap)
        issues.forEach { println("${it.kind}: ${it.node.shortClass} ${it.detail}") }

        val noLabel = issues.filter { it.kind == A11yIssue.Kind.NO_LABEL }.map { it.node.shortClass }
        assertEquals(listOf("ImageButton"), noLabel, "a label inside a child counts; disabled elements are skipped")

        val small = issues.single { it.kind == A11yIssue.Kind.SMALL_TARGET }
        assertEquals("ImageButton", small.node.shortClass)
        assertTrue(small.detail.startsWith("23 × 23 dp"), small.detail) // 60 px at 420 dpi

        val contrast = issues.filter { it.kind == A11yIssue.Kind.LOW_CONTRAST }.map { it.node.text }
        assertEquals(listOf("Faint"), contrast)
    }

    @Test
    fun contrastMath() {
        assertEquals(21.0, AccessibilityAudit.ratio(1.0, 0.0), 0.01)
        assertEquals(1.0, AccessibilityAudit.ratio(0.5, 0.5), 0.01)
        // #767676 on white is the classic "just passes" grey (4.54:1); rounding keeps it near.
        val grey = AccessibilityAudit.luminance(0x707070)
        val white = AccessibilityAudit.luminance(0xF0F0F0)
        assertTrue(AccessibilityAudit.ratio(white, grey) in 4.0..5.2)
    }

    @Test
    fun checksTheSampleAppsOnADevice() = runBlocking<Unit> {
        if (System.getenv("PEEKR_E2E") != "1") return@runBlocking println("Skipping (set PEEKR_E2E=1)")
        val adb = assertNotNull(Adb.locate())
        val serial = adb.devices().first()
        val inspector = AndroidLayoutInspector(adb, serial)
        for (activity in listOf("dev.peekr.sample/.MainActivity", "com.example.simple_to_do/.MainActivity")) {
            if (activity.substringBefore('/') !in adb.shell(serial, "pm list packages ${activity.substringBefore('/')}")) continue
            adb.shell(serial, "am start -W -n $activity")
            Thread.sleep(1_500)
            val issues = AccessibilityAudit.audit(inspector.capture())
            println("$activity: ${issues.size} issues")
            issues.forEach { println("  ${it.kind}: ${it.node.shortClass} ${it.node.text ?: it.node.contentDescription ?: ""} — ${it.detail}") }
        }
        adb.shell(serial, "am start -W -n dev.peekr.sample/.MainActivity")
    }
}
