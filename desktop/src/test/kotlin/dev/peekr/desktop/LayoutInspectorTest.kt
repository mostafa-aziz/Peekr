package dev.peekr.desktop

import dev.peekr.desktop.connection.Adb
import dev.peekr.desktop.connection.AdbAppActions
import dev.peekr.desktop.connection.AndroidLayoutInspector
import dev.peekr.desktop.connection.PxRect
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The layout inspector (uiautomator dumps) and the TalkBack switch. Parser tests always run; device
 * tests need PEEKR_E2E=1, an emulator with the sample app, and (for Compose) SimpleTodo installed:
 * PEEKR_E2E=1 ./gradlew :desktop:test --tests '*LayoutInspectorTest*'
 */
class LayoutInspectorTest {

    // A trimmed real dump: a View-based screen, plus what Compose elements look like.
    private val dump = """
        <?xml version='1.0' encoding='UTF-8' standalone='yes' ?><hierarchy rotation="0">
        <node index="0" text="" resource-id="" class="android.widget.FrameLayout" package="dev.peekr.sample" content-desc="" checkable="false" checked="false" clickable="false" enabled="true" focusable="false" focused="false" scrollable="false" long-clickable="false" password="false" selected="false" bounds="[0,0][1080,2400]">
          <node index="0" text="" resource-id="com.example:id/list" class="android.widget.LinearLayout" package="dev.peekr.sample" content-desc="" checkable="false" checked="false" clickable="false" enabled="true" focusable="false" focused="false" scrollable="true" long-clickable="false" password="false" selected="false" bounds="[48,111][1032,2352]">
            <node index="0" text="Write logs" resource-id="com.example:id/write" class="android.widget.Button" package="dev.peekr.sample" content-desc="" checkable="false" checked="false" clickable="true" enabled="true" focusable="true" focused="false" scrollable="false" long-clickable="false" password="false" selected="false" bounds="[48,168][1032,294]" />
            <node index="1" text="" resource-id="" class="android.view.View" package="dev.peekr.sample" content-desc="Add item" checkable="false" checked="false" clickable="true" enabled="false" focusable="true" focused="false" scrollable="false" long-clickable="false" password="false" selected="false" bounds="[900,2100][1032,2232]" />
            <node index="2" text="" resource-id="" class="android.widget.ImageButton" package="dev.peekr.sample" content-desc="" checkable="false" checked="false" clickable="true" enabled="true" focusable="true" focused="false" scrollable="false" long-clickable="false" password="false" selected="false" bounds="[48,300][174,426]" />
          </node>
        </node></hierarchy>UI hierchary dumped to: /dev/tty
    """.trimIndent()

    @Test
    fun parsesTheTree() {
        val root = AndroidLayoutInspector.parse(dump)
        assertEquals("FrameLayout", root.shortClass)
        val list = root.children.single()
        assertEquals("list", list.shortId)
        assertEquals(listOf("scrollable"), list.states)
        val (button, compose, image) = list.children
        assertEquals("Write logs", button.text)
        assertEquals(PxRect(48, 168, 1032, 294), button.bounds)
        assertEquals(984, button.bounds.width)
        assertEquals(listOf("clickable", "focusable"), button.states)
        assertEquals("0.0.0", button.path)
        assertEquals("Add item", compose.contentDescription)
        assertEquals("View", compose.shortClass)
        assertTrue("disabled" in compose.states)
        assertNull(image.text)
        assertEquals(5, root.flatten().size)
    }

    @Test
    fun picksTheDeepestElementUnderThePoint() {
        val root = AndroidLayoutInspector.parse(dump)
        assertEquals("Write logs", root.nodeAt(500, 200)?.text)
        assertEquals("list", root.nodeAt(500, 1000)?.shortId) // inside the list, between buttons
        assertEquals("FrameLayout", root.nodeAt(10, 10)?.shortClass) // outside the list
        assertNull(root.nodeAt(2000, 10))
        assertTrue(root.flatten().single { it.matches("add ITEM") }.contentDescription == "Add item")
        assertFalse(root.matches(""))
    }

    @Test
    fun wrapsSeveralWindowsAndRejectsGarbage() {
        val two = AndroidLayoutInspector.parse(
            """<hierarchy rotation="0"><node class="a.Main" package="p" bounds="[0,0][100,200]"/><node class="a.Dialog" package="p" bounds="[10,50][90,150]"/></hierarchy>""",
        )
        assertEquals("Screen", two.className)
        assertEquals(2, two.children.size)
        assertEquals(PxRect(0, 0, 100, 200), two.bounds)
        assertEquals("Dialog", two.nodeAt(50, 100)?.shortClass, "the later window is on top")
        assertTrue(runCatching { AndroidLayoutInspector.parse("ERROR: could not get idle state.") }.isFailure)
    }

    // ---- device ----

    private val e2e = System.getenv("PEEKR_E2E") == "1"
    private val adb by lazy { assertNotNull(Adb.locate(), "adb not found") }
    private val serial by lazy { adb.devices().first() }

    @Test
    fun inspectsAViewBasedApp() = runBlocking<Unit> {
        if (!e2e) return@runBlocking println("Skipping (set PEEKR_E2E=1)")
        adb.shell(serial, "am start -W -n dev.peekr.sample/.MainActivity")
        Thread.sleep(1_000)
        val snap = AndroidLayoutInspector(adb, serial).capture()
        println("Sample: ${snap.nodes.size} elements, front=${snap.foregroundPackage}, density=${snap.densityDpi}, screenshot=${snap.screenshotPng?.size} B")
        assertEquals("dev.peekr.sample", snap.foregroundPackage)
        assertNotNull(snap.screenshotPng)
        assertTrue(snap.densityDpi > 100)
        val button = snap.nodes.first { it.text.equals("Write logs", ignoreCase = true) }
        assertEquals("Button", button.shortClass)
        assertTrue("clickable" in button.states)
        val b = button.bounds
        assertTrue(b.width > 0 && b.height > 0 && b.right <= snap.root.bounds.right, "bounds $b")
        // Clicking the middle of the button on the screenshot selects the button.
        assertEquals(button, snap.root.nodeAt((b.left + b.right) / 2, (b.top + b.bottom) / 2))
        println("Button: $b = ${snap.dp(b.width)} x ${snap.dp(b.height)} dp")
    }

    @Test
    fun inspectsAComposeApp() = runBlocking<Unit> {
        if (!e2e) return@runBlocking println("Skipping (set PEEKR_E2E=1)")
        val pkg = "com.example.simple_to_do"
        if (pkg !in adb.shell(serial, "pm list packages $pkg")) return@runBlocking println("Skipping: SimpleTodo isn't installed")
        adb.shell(serial, "am start -W -n $pkg/.MainActivity")
        Thread.sleep(1_500)
        val snap = AndroidLayoutInspector(adb, serial).capture()
        println("SimpleTodo: ${snap.nodes.size} elements: ${snap.nodes.mapNotNull { it.text ?: it.contentDescription }}")
        assertEquals(pkg, snap.foregroundPackage)
        val add = snap.nodes.first { it.contentDescription == "Add item" }
        assertTrue("clickable" in add.states || snap.nodes.any { "clickable" in it.states && it.bounds.contains(add.bounds.left + 1, add.bounds.top + 1) })
        assertTrue(snap.nodes.any { it.text == "Items" }, "the title")
        adb.shell(serial, "am start -W -n dev.peekr.sample/.MainActivity") // back to the sample for later tests
    }

    @Test
    fun switchesTalkBackKeepingOtherServices() {
        if (!e2e) return println("Skipping (set PEEKR_E2E=1)")
        val actions = AdbAppActions(adb, serial, "dev.peekr.sample")
        if (actions.screenReaderOn() == null) return println("Skipping: TalkBack isn't installed")
        val original = adb.shell(serial, "settings get secure enabled_accessibility_services").trim()
        val originalEnabled = adb.shell(serial, "settings get secure accessibility_enabled").trim()
        // A real installed service (Android drops unknown ones), standing in for e.g. a password manager.
        val other = "com.android.systemui.accessibility.accessibilitymenu/com.android.systemui.accessibility.accessibilitymenu.AccessibilityMenuService"
        if ("accessibilitymenu" !in adb.shell(serial, "pm list packages accessibilitymenu")) return println("Skipping: no Accessibility Menu to use as the other service")
        try {
            adb.shell(serial, "settings put secure enabled_accessibility_services '$other'")
            actions.setScreenReader(true)
            assertEquals(true, actions.screenReaderOn())
            val on = adb.shell(serial, "settings get secure enabled_accessibility_services").trim()
            assertTrue("accessibilitymenu" in on && "TalkBackService" in on, on)
            assertEquals("1", adb.shell(serial, "settings get secure accessibility_enabled").trim())

            actions.setScreenReader(false)
            assertEquals(false, actions.screenReaderOn())
            val off = adb.shell(serial, "settings get secure enabled_accessibility_services").trim()
            assertTrue("accessibilitymenu" in off && "TalkBack" !in off, "other services stay: $off")
            println("TalkBack: on -> $on, off -> back to just the other service")
        } finally {
            if (original == "null" || original.isEmpty()) adb.shell(serial, "settings delete secure enabled_accessibility_services")
            else adb.shell(serial, "settings put secure enabled_accessibility_services '$original'")
            adb.shell(serial, "settings put secure accessibility_enabled ${originalEnabled.ifEmpty { "0" }}")
        }
    }
}
