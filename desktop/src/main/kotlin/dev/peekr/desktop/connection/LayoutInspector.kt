package dev.peekr.desktop.connection

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.nio.file.Files
import javax.xml.parsers.DocumentBuilderFactory

/** A rectangle in screen pixels. */
data class PxRect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width get() = right - left
    val height get() = bottom - top
    fun contains(x: Int, y: Int) = x in left until right && y in top until bottom
    override fun toString() = "[$left,$top][$right,$bottom]"
}

/** One element on screen, as Android's accessibility layer reports it (View or Compose semantics node). */
data class UiNode(
    /** Position in the tree, e.g. "0.2.1"; stable within one snapshot. */
    val path: String,
    val className: String,
    val resourceId: String?,
    val text: String?,
    val contentDescription: String?,
    val hint: String?,
    val packageName: String?,
    val bounds: PxRect,
    /** clickable, enabled, focused, checked, selected, scrollable… only the ones that are true. */
    val states: List<String>,
    val children: List<UiNode>,
) {
    /** "TextView", or "View" for Compose nodes. */
    val shortClass: String get() = className.substringAfterLast('.').ifEmpty { "Node" }
    /** "title" from "com.example:id/title". */
    val shortId: String? get() = resourceId?.substringAfter(":id/")

    fun flatten(): List<UiNode> = listOf(this) + children.flatMap { it.flatten() }

    /** The deepest element containing the point; later siblings are drawn on top, so they win. */
    fun nodeAt(x: Int, y: Int): UiNode? {
        if (!bounds.contains(x, y)) return null
        return children.asReversed().firstNotNullOfOrNull { it.nodeAt(x, y) } ?: this
    }

    /** Whether this node mentions [query] in its class, id, text or description. */
    fun matches(query: String): Boolean = query.isNotBlank() &&
        listOfNotNull(className, resourceId, text, contentDescription, hint).any { it.contains(query, ignoreCase = true) }
}

/** What was on screen at one moment: the element tree and a screenshot of it. */
class LayoutSnapshot(
    val root: UiNode,
    val screenshotPng: ByteArray?,
    /** Screen density in dpi; dp = px * 160 / dpi. */
    val densityDpi: Int,
    val capturedAt: Long,
) {
    val nodes: List<UiNode> by lazy { root.flatten() }
    /** The app the front window belongs to. */
    val foregroundPackage: String? get() = nodes.firstNotNullOfOrNull { it.packageName?.takeIf(String::isNotEmpty) }
    fun dp(px: Int): Float = px * 160f / densityDpi
}

/** Where the Layout inspector gets its snapshots from: Android (uiautomator) or the iOS Simulator. */
interface LayoutSource {
    suspend fun capture(): LayoutSnapshot
    /** Smallest comfortable touch target: 48 dp on Android, 44 pt on iOS. */
    val minTargetDp: Int
    /** "dp" or "pt", for sizes shown to the user. */
    val unit: String
    /** What the tree is made of, shown before anything is selected. */
    val explanation: String
}

/**
 * Reads what's on an Android screen with `uiautomator dump` (the front window's element tree) plus a
 * screenshot. Needs no SDK and works for Views and Compose alike. It shows what accessibility sees:
 * Compose elements appear as their semantics (text, descriptions, roles), not as composable names.
 */
class AndroidLayoutInspector(private val adb: Adb, private val serial: String) : LayoutSource {
    override val minTargetDp = 48
    override val unit = "dp"
    override val explanation =
        "This is what Android's accessibility layer sees, so it works for Views and Compose without the SDK. " +
            "Compose elements show up with their text and descriptions rather than composable names."

    override suspend fun capture(): LayoutSnapshot = coroutineScope {
        val screenshot = async(Dispatchers.IO) { screenshot() }
        val density = async(Dispatchers.IO) { density() }
        val root = dumpWithRetry()
        LayoutSnapshot(root, screenshot.await(), density.await(), System.currentTimeMillis())
    }

    /** uiautomator refuses while the screen is animating ("could not get idle state"), so try a few times. */
    private suspend fun dumpWithRetry(): UiNode {
        var lastProblem = ""
        repeat(4) { attempt ->
            val out = kotlinx.coroutines.withContext(Dispatchers.IO) {
                adb.run("-s", serial, "exec-out", "uiautomator dump /dev/tty")
            }
            if ("<hierarchy" in out) return parse(out)
            lastProblem = out.lines().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
            delay(500L * (attempt + 1))
        }
        throw IllegalStateException(
            when {
                "idle" in lastProblem -> "The screen kept changing, so Android couldn't read it. Stop animations or videos, then capture again."
                lastProblem.isEmpty() -> "Android returned nothing for the screen. Is the device unlocked?"
                else -> "Android couldn't read the screen: $lastProblem"
            },
        )
    }

    private fun screenshot(): ByteArray? {
        val file = Files.createTempFile("peekr-layout", ".png").toFile()
        return try {
            if (adb.execOutToFile(serial, "screencap -p", file)) file.readBytes().takeIf { it.isNotEmpty() } else null
        } finally {
            file.delete()
        }
    }

    private fun density(): Int {
        val out = adb.shell(serial, "wm density")
        return (Regex("""Override density: (\d+)""").find(out) ?: Regex("""Physical density: (\d+)""").find(out))
            ?.groupValues?.get(1)?.toIntOrNull() ?: 160
    }

    companion object {
        private val BOUNDS = Regex("""\[(-?\d+),(-?\d+)]\[(-?\d+),(-?\d+)]""")
        private val STATES = listOf(
            "clickable", "long-clickable", "checkable", "checked", "focusable", "focused",
            "scrollable", "selected", "password",
        )

        /** Parses uiautomator's XML (anything after `</hierarchy>`, like its "dumped to" note, is ignored). */
        fun parse(xml: String): UiNode {
            val start = xml.indexOf("<?xml").takeIf { it >= 0 } ?: xml.indexOf("<hierarchy")
            val end = xml.lastIndexOf("</hierarchy>")
            require(start >= 0 && end > start) { "Not a uiautomator dump" }
            val body = xml.substring(start, end + "</hierarchy>".length)
            val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(ByteArrayInputStream(body.toByteArray()))
            val hierarchy = doc.documentElement
            val tops = hierarchy.childElements("node").mapIndexed { i, e -> node(e, "$i") }
            // Usually one window root; wrap several (dialogs, popups) so there's always one tree.
            return tops.singleOrNull() ?: UiNode(
                path = "root", className = "Screen", resourceId = null, text = null, contentDescription = null, hint = null,
                packageName = tops.firstOrNull()?.packageName, bounds = union(tops.map { it.bounds }), states = emptyList(), children = tops,
            )
        }

        private fun node(e: Element, path: String): UiNode {
            fun attr(name: String) = e.getAttribute(name).takeIf { it.isNotEmpty() }
            val b = BOUNDS.find(e.getAttribute("bounds"))?.groupValues?.drop(1)?.map(String::toInt) ?: listOf(0, 0, 0, 0)
            val states = buildList {
                if (e.getAttribute("enabled") == "false") add("disabled")
                STATES.forEach { if (e.getAttribute(it) == "true") add(it) }
            }
            return UiNode(
                path = path,
                className = attr("class") ?: "",
                resourceId = attr("resource-id"),
                text = attr("text"),
                contentDescription = attr("content-desc"),
                hint = attr("hint"),
                packageName = attr("package"),
                bounds = PxRect(b[0], b[1], b[2], b[3]),
                states = states,
                children = e.childElements("node").mapIndexed { i, c -> node(c, "$path.$i") },
            )
        }

        private fun Element.childElements(tag: String): List<Element> {
            val list = childNodes
            return (0 until list.length).mapNotNull { list.item(it) as? Element }.filter { it.tagName == tag }
        }

        private fun union(rects: List<PxRect>) = if (rects.isEmpty()) PxRect(0, 0, 0, 0) else PxRect(
            rects.minOf { it.left }, rects.minOf { it.top }, rects.maxOf { it.right }, rects.maxOf { it.bottom },
        )
    }
}
