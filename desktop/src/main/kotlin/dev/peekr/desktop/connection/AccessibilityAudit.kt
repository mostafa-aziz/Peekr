package dev.peekr.desktop.connection

import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** One accessibility problem on screen, tied to the element it's about. */
data class A11yIssue(val kind: Kind, val node: UiNode, val detail: String) {
    enum class Kind(val title: String, val fix: String) {
        NO_LABEL(
            "No label for screen readers",
            "Give it a content description (Android) or accessibility label (iOS), or put text inside it.",
        ),
        SMALL_TARGET(
            "Touch target too small",
            "Make the tappable area bigger (padding or a minimum size) without changing how it looks.",
        ),
        LOW_CONTRAST(
            "Text may be hard to read",
            "Use a darker or lighter text or background color. Normal text needs a contrast of at least 4.5:1.",
        ),
    }
}

/**
 * Checks a [LayoutSnapshot] for common accessibility problems:
 * - actionable elements (clickable, checkable…) a screen reader has nothing to announce for;
 * - touch targets smaller than the platform minimum (48 dp on Android, 44 pt on iOS);
 * - text whose colors, sampled from the screenshot, contrast less than WCAG's 4.5:1.
 * The contrast check is an estimate from pixels, so it's worded as "may be".
 */
object AccessibilityAudit {

    fun audit(snapshot: LayoutSnapshot, minTargetDp: Int = 48): List<A11yIssue> {
        val image = snapshot.screenshotPng?.let { runCatching { ImageIO.read(ByteArrayInputStream(it)) }.getOrNull() }
        val screen = snapshot.root.bounds
        val issues = mutableListOf<A11yIssue>()
        for (node in snapshot.nodes) {
            if (node.bounds.width <= 0 || node.bounds.height <= 0) continue
            // Elements mostly off screen (scrolled away) can't be judged.
            if (!onScreen(node.bounds, screen)) continue

            if (node.isActionable && !node.hasLabelInside()) {
                issues += A11yIssue(A11yIssue.Kind.NO_LABEL, node, "${node.shortClass} is ${node.actionWord} but has no text or description.")
            }
            if (node.isActionable) {
                val w = snapshot.dp(node.bounds.width)
                val h = snapshot.dp(node.bounds.height)
                if (w < minTargetDp - 0.5f || h < minTargetDp - 0.5f) {
                    val unit = if (minTargetDp == 44) "pt" else "dp"
                    issues += A11yIssue(
                        A11yIssue.Kind.SMALL_TARGET, node,
                        "%.0f × %.0f %s; the minimum is %d × %d %s.".format(w, h, unit, minTargetDp, minTargetDp, unit),
                    )
                }
            }
            val text = node.text
            if (image != null && !text.isNullOrBlank()) {
                contrast(image, node.bounds, snapshot.root.bounds)?.let { ratio ->
                    if (ratio < 4.5) {
                        issues += A11yIssue(A11yIssue.Kind.LOW_CONTRAST, node, "“${text.take(40)}”: contrast about %.1f:1; at least 4.5:1 is needed.".format(ratio))
                    }
                }
            }
        }
        return issues
    }

    private fun onScreen(b: PxRect, screen: PxRect): Boolean {
        val w = min(b.right, screen.right) - max(b.left, screen.left)
        val h = min(b.bottom, screen.bottom) - max(b.top, screen.top)
        return w > 0 && h > 0 && w * h * 2 >= b.width * b.height
    }

    /**
     * The contrast between the two main colors inside [bounds]: the most common one (background) and
     * the most common one that clearly differs from it (text). Null when there's no clear second color.
     */
    internal fun contrast(image: BufferedImage, bounds: PxRect, screen: PxRect): Double? {
        // The screenshot can be a different size than the element coordinates (e.g. iOS points vs pixels).
        val sx = image.width.toDouble() / screen.right.coerceAtLeast(1)
        val sy = image.height.toDouble() / screen.bottom.coerceAtLeast(1)
        val left = (bounds.left * sx).toInt().coerceIn(0, image.width - 1)
        val right = (bounds.right * sx).toInt().coerceIn(left + 1, image.width)
        val top = (bounds.top * sy).toInt().coerceIn(0, image.height - 1)
        val bottom = (bounds.bottom * sy).toInt().coerceIn(top + 1, image.height)
        // Histogram of colors, rounded so antialiasing shades fall together; sample at most ~40k pixels.
        val step = max(1, ((right - left) * (bottom - top) / 40_000.0).pow(0.5).toInt())
        val counts = HashMap<Int, Int>()
        var total = 0
        for (y in top until bottom step step) for (x in left until right step step) {
            val rgb = image.getRGB(x, y) and 0xF0F0F0
            counts[rgb] = (counts[rgb] ?: 0) + 1
            total++
        }
        if (total < 20) return null
        val ranked = counts.entries.sortedByDescending { it.value }
        val background = ranked.first().key
        // The text color: common enough to be glyphs (not a stray antialiasing pixel), and of those the one
        // that stands out most. (An element's area can include a margin or border in a third color; the
        // glyphs are what has to be readable.)
        val text = ranked.drop(1)
            .filter { it.value >= total * 0.01 && abs(luminance(it.key) - luminance(background)) > 0.02 }
            .maxByOrNull { abs(luminance(it.key) - luminance(background)) }?.key
            ?: return null
        return ratio(luminance(background), luminance(text))
    }

    internal fun ratio(l1: Double, l2: Double): Double = (max(l1, l2) + 0.05) / (min(l1, l2) + 0.05)

    /** WCAG relative luminance of an RGB color. */
    internal fun luminance(rgb: Int): Double {
        fun channel(c: Int): Double {
            val v = (c + 8).coerceAtMost(255) / 255.0 // undo the rounding to 0xF0
            return if (v <= 0.03928) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(rgb shr 16 and 0xFF) + 0.7152 * channel(rgb shr 8 and 0xFF) + 0.0722 * channel(rgb and 0xFF)
    }
}

/** Something a user can activate: tap, long-press or toggle. */
val UiNode.isActionable: Boolean
    get() = "disabled" !in states && ("clickable" in states || "long-clickable" in states || "checkable" in states)

private val UiNode.actionWord: String
    get() = when {
        "checkable" in states -> "a checkbox or switch"
        else -> "tappable"
    }

/** Whether a screen reader has something to read: its own text or description, or a child's. */
fun UiNode.hasLabelInside(): Boolean =
    !text.isNullOrBlank() || !contentDescription.isNullOrBlank() || children.any { it.hasLabelInside() }
