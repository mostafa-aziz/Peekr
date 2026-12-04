package dev.peekr.desktop

import dev.peekr.desktop.connection.PxRect
import dev.peekr.desktop.connection.SimulatorLayoutInspector
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Parsing what the iOS layout snippet prints (the snippet itself runs on CI's Mac, in SimulatorModeTest). */
class SimulatorLayoutTest {

    @Test
    fun buildsTheTreeInScreenshotPixels() {
        val body = listOf(
            "scale\t3.000000\t393.000000\t852.000000",
            "0\tUIWindow\t0.0\t0.0\t393.0\t852.0\t\t\t\t",
            "1\t_UIHostingView\t0.0\t0.0\t393.0\t852.0\t\t\t\t",
            "2\tSwiftUI.AccessibilityNode\t16.0\t120.0\t361.0\t44.0\t\tWrite logs\t\tbutton,element",
            "2\tSwiftUI.AccessibilityNode\t16.0\t170.0\t20.0\t20.0\t\t\tclose\tbutton,element,notEnabled",
            "1\tUILabel\t20.0\t60.0\t200.0\t30.0\tPeekr\t\ttitle\telement,header",
        ).joinToString("\n")
        val (root, scale) = SimulatorLayoutInspector.parse(body)
        assertEquals(3.0, scale)
        assertEquals("UIWindow", root.className)
        assertEquals(PxRect(0, 0, 1179, 2556), root.bounds)
        val (hosting, label) = root.children
        assertEquals(2, hosting.children.size)
        val button = hosting.children[0]
        assertEquals("Write logs", button.contentDescription)
        assertEquals(PxRect(48, 360, 1131, 492), button.bounds)
        assertTrue("clickable" in button.states && "focusable" in button.states)
        val close = hosting.children[1]
        assertEquals("close", close.resourceId)
        assertTrue("disabled" in close.states)
        assertEquals("Peekr", label.text)
        assertEquals("title", label.shortId)
        assertTrue("header" in label.states)
        assertEquals("0.0.1", close.path)
    }
}
