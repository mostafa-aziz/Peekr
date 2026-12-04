package dev.peekr.desktop

import dev.peekr.desktop.connection.PxRect
import dev.peekr.desktop.connection.SimulatorLayoutInspector
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Parsing what the iOS layout snippet prints (the snippet itself runs on CI's Mac, in SimulatorModeTest). */
class SimulatorLayoutTest {

    @Test
    fun buildsTheTreeInScreenshotPixels() {
        val body = listOf(
            "scale\t3\tNSRect: {{0, 0}, {393, 852}}",
            "0\tUIWindow\tNSRect: {{0, 0}, {393, 852}}\t\t\t\t0\t0\t0",
            "1\t_UIHostingView\tNSRect: {{0, 0}, {393, 852}}\t\t\t\t0\t0\t0",
            // SwiftUI elements: label, traits (1 = button), accessibility element.
            "2\tSwiftUI.AccessibilityNode\tNSRect: {{16, 120}, {361, 44}}\t\tWrite logs\t\t1\t1\t0",
            "2\tSwiftUI.AccessibilityNode\tNSRect: {{16, 170}, {20.5, 20}}\t\t\tclose\t257\t1\t0", // button + not enabled
            "1\tUILabel\tNSRect: {{20, 60}, {200, 30}}\tPeekr\t\ttitle\t65600\t1\t0",            // static text + header
            "1\tUIButton\tNSRect: {{20, 700}, {100, 44}}\tSave\t\t\t0\t0\t1",                     // an enabled UIControl
            "1\tUIView\t(null)\t\t\t\t(null)\t(null)\t0",                                         // nothing known
        ).joinToString("\n")
        val (root, scale) = SimulatorLayoutInspector.parse(body)
        assertEquals(3.0, scale)
        assertEquals("UIWindow", root.className)
        assertEquals(PxRect(0, 0, 1179, 2556), root.bounds)
        val (hosting, label, saveButton, unknown) = root.children
        val button = hosting.children[0]
        assertEquals("Write logs", button.contentDescription)
        assertEquals(PxRect(48, 360, 1131, 492), button.bounds)
        assertEquals(listOf("clickable", "focusable"), button.states)
        val close = hosting.children[1]
        assertEquals("close", close.resourceId)
        assertTrue("disabled" in close.states && "clickable" in close.states)
        assertEquals(109, close.bounds.right) // (16 + 20.5) * 3
        assertEquals("Peekr", label.text)
        assertEquals("title", label.shortId)
        assertTrue("header" in label.states)
        assertTrue("clickable" in saveButton.states, "an enabled UIControl is tappable")
        assertEquals(PxRect(0, 0, 0, 0), unknown.bounds)
        assertEquals("0.0.1", close.path)
    }

    @Test
    fun readsNsValueRectangles() {
        assertEquals(listOf(16.0, 120.0, 361.0, 44.0), SimulatorLayoutInspector.rect("NSRect: {{16, 120}, {361, 44}}"))
        assertEquals(listOf(-1.5, 0.0, 2e3, 44.25), SimulatorLayoutInspector.rect("NSRect: {{-1.5, 0}, {2e+03, 44.25}}"))
        assertNull(SimulatorLayoutInspector.rect("(null)"))
    }
}
