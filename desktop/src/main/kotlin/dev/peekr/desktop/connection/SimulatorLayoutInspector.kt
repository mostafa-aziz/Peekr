package dev.peekr.desktop.connection

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.nio.file.Files

/**
 * Reads an iOS Simulator app's screen the way Xcode's View Debugger does: it attaches the debugger
 * (lldb) to the app's process for a moment, runs a small Objective-C snippet that lists every view and
 * accessibility element (where SwiftUI's buttons and texts show up), then detaches. The app pauses for
 * about a second while that happens.
 */
class SimulatorLayoutInspector(
    private val simctl: Simctl,
    private val udid: String,
    private val bundleId: String,
    private val executable: String,
) : LayoutSource {
    override val minTargetDp = 44
    override val unit = "pt"
    override val explanation =
        "Read through the debugger, like Xcode's View Debugger: UIKit views by class, plus the accessibility " +
            "elements VoiceOver would use, which is where SwiftUI's buttons and texts appear. Sizes are in points."

    override suspend fun capture(): LayoutSnapshot = coroutineScope {
        val screenshot = async(Dispatchers.IO) { screenshot() }
        val (root, scale) = withContext(Dispatchers.IO) { dump() }
        LayoutSnapshot(root, screenshot.await(), densityDpi = (160 * scale).toInt(), capturedAt = System.currentTimeMillis())
    }

    private fun screenshot(): ByteArray? {
        val file = Files.createTempFile("peekr-ios-layout", ".png").toFile()
        return try {
            simctl.run("io", udid, "screenshot", file.absolutePath)
            file.readBytes().takeIf { it.isNotEmpty() }
        } finally {
            file.delete()
        }
    }

    private fun pid(): Int {
        val line = runCommand(listOf("ps", "-Ax", "-o", "pid=,command="), timeoutSeconds = 10).lineSequence()
            .firstOrNull { it.contains("/$udid/") && it.substringBefore(" -").trimEnd().endsWith(".app/$executable") }
            ?: error("$bundleId isn't running. Start it in the Simulator, then capture again.")
        return line.trim().substringBefore(' ').toInt()
    }

    private fun dump(): Pair<UiNode, Double> {
        val out = runCommand(
            listOf(
                "/usr/bin/xcrun", "lldb", "--batch", "--no-lldbinit", "-p", pid().toString(),
                "-o", "thread select 1",
                // Foundation only: importing UIKit can stall the debugger, so the snippet reads every UIKit
                // property through key-value coding (debugger expressions can't catch exceptions, so it
                // only asks objects for properties they have).
                "-o", "expr -l objc -- @import Foundation",
                "-o", "expr -l objc -O --timeout 60000000 --ignore-breakpoints true -- ${snippet()}",
                "-o", "process detach",
            ),
            timeoutSeconds = 120,
        )
        val body = out.substringAfter("PEEKR-BEGIN", "").substringBefore("PEEKR-END", "")
        if (body.isBlank()) {
            val reason = out.lines().firstOrNull { "error" in it.lowercase() || "attach failed" in it.lowercase() }?.trim()
            // The debugger's own last lines, so the cause can be seen (and reported) without running it by hand.
            val tail = out.lines().filter { it.isNotBlank() }.takeLast(25).joinToString("\n")
            throw IllegalStateException(
                when {
                    reason == null -> "The debugger didn't return the screen. Is the app showing in the Simulator?"
                    "attach" in reason.lowercase() || "not allowed" in reason.lowercase() ->
                        "macOS didn't let the debugger attach to the app. Run `DevToolsSecurity -enable` once in Terminal, then try again. ($reason)"
                    else -> "The debugger couldn't read the screen: $reason"
                } + "\n\nDebugger output:\n$tail",
            )
        }
        return parse(body)
    }

    companion object {
        /**
         * The snippet, one statement per line (joined into one line for lldb). Every UIKit property is read
         * with valueForKey: (by its getter's name, and only if the object has it), so it compiles without
         * UIKit's headers; rectangles come back as NSValue
         * descriptions ("NSRect: {{x, y}, {w, h}}"). It prints a "scale" line, then one tab-separated line
         * per view or accessibility element: depth, class, frame (screen points), text, accessibility
         * label, identifier, traits (a number), whether it's an accessibility element, whether it's an
         * enabled UIControl.
         */
        internal fun snippet(accessibilityElements: Boolean = true): String = """
            NSMutableString *o = [NSMutableString stringWithString:@"PEEKR-BEGIN\n"];
            id (^get)(id, NSString *) = ^id(id obj, NSString *key) { return [obj respondsToSelector:NSSelectorFromString(key)] ? [obj valueForKey:key] : nil; };
            id screen = get(NSClassFromString(@"UIScreen"), @"mainScreen");
            [o appendFormat:@"scale\t%@\t%@\n", get(screen, @"scale"), get(screen, @"bounds")];
            NSString *(^clean)(id) = ^NSString *(id s) { if (![s isKindOfClass:[NSString class]]) return @""; return [[[(NSString *)s stringByReplacingOccurrencesOfString:@"\t" withString:@" "] stringByReplacingOccurrencesOfString:@"\n" withString:@" "] stringByReplacingOccurrencesOfString:@"\r" withString:@" "]; };
            void (^line)(int, id, id, BOOL) = ^(int d, id e, id text, BOOL control) { [o appendFormat:@"%d\t%@\t%@\t%@\t%@\t%@\t%@\t%@\t%@\n", d, NSStringFromClass([e class]), get(e, @"accessibilityFrame"), clean(text), clean(get(e, @"accessibilityLabel")), clean(get(e, @"accessibilityIdentifier")), get(e, @"accessibilityTraits"), get(e, @"isAccessibilityElement"), control ? @"1" : @"0"]; };
            Class viewClass = NSClassFromString(@"UIView");
            __block void (^element)(id, int);
            __block void (^walk)(id, int);
            element = ^(id e, int d) { line(d, e, nil, NO); id kids = get(e, @"accessibilityElements"); if ([kids isKindOfClass:[NSArray class]] && [(NSArray *)kids count] < 300) for (id k in (NSArray *)kids) if (![k isKindOfClass:viewClass]) element(k, d + 1); };
            walk = ^(id v, int d) { if ([get(v, @"isHidden") boolValue] || [get(v, @"alpha") doubleValue] < 0.01) return; id text = nil; if ([v isKindOfClass:NSClassFromString(@"UILabel")] || [v isKindOfClass:NSClassFromString(@"UITextView")]) text = get(v, @"text"); else if ([v isKindOfClass:NSClassFromString(@"UITextField")]) { text = get(v, @"text"); if ([(NSString *)clean(text) length] == 0) text = get(v, @"placeholder"); } else if ([v isKindOfClass:NSClassFromString(@"UIButton")]) text = get(v, @"currentTitle"); BOOL control = [v isKindOfClass:NSClassFromString(@"UIControl")] && [get(v, @"isEnabled") boolValue]; line(d, v, text, control); id subviews = get(v, @"subviews"); if ([subviews isKindOfClass:[NSArray class]]) for (id s in (NSArray *)subviews) walk(s, d + 1); id kids = get(v, @"accessibilityElements"); if ([kids isKindOfClass:[NSArray class]] && [(NSArray *)kids count] < 300) for (id k in (NSArray *)kids) if (![k isKindOfClass:viewClass]) element(k, d + 1); };
            id app = get(NSClassFromString(@"UIApplication"), @"sharedApplication");
            id scenes = get(app, @"connectedScenes");
            if ([scenes isKindOfClass:[NSSet class]]) for (id scene in (NSSet *)scenes) { id windows = get(scene, @"windows"); if ([windows isKindOfClass:[NSArray class]]) for (id w in (NSArray *)windows) walk(w, 0); }
            [o appendString:@"PEEKR-END"];
            o;
        """.trimIndent().lines().joinToString(" ") { it.trim() }.let { code ->
            // Without the accessibility-elements part (for narrowing down problems): views only.
            if (accessibilityElements) code
            else code.replace(Regex("""id kids = get\((e|v), @"accessibilityElements"\);.*?element\(k, d \+ 1\);"""), "")
        }

        private val RECT = Regex("""\{\{(-?[\d.e+-]+), (-?[\d.e+-]+)}, \{(-?[\d.e+-]+), (-?[\d.e+-]+)}}""")

        /** (x, y, width, height) from an NSValue description like "NSRect: {{16, 120}, {361, 44}}". */
        internal fun rect(text: String): List<Double>? =
            RECT.find(text)?.groupValues?.drop(1)?.map { it.toDoubleOrNull() ?: 0.0 }

        // UIAccessibilityTraits bits.
        private const val BUTTON = 1L
        private const val LINK = 1L shl 1
        private const val SELECTED = 1L shl 3
        private const val NOT_ENABLED = 1L shl 8
        private const val ADJUSTABLE = 1L shl 12
        private const val HEADER = 1L shl 16

        /** Builds the element tree from the snippet's lines; coordinates become screenshot pixels. */
        fun parse(body: String): Pair<UiNode, Double> {
            val rows = body.lines().filter { it.isNotBlank() }
            val header = rows.firstOrNull { it.startsWith("scale\t") }?.split('\t')
            val scale = header?.getOrNull(1)?.toDoubleOrNull() ?: 2.0
            val screenRect = header?.getOrNull(2)?.let(::rect)

            class Draft(val depth: Int, val fields: List<String>, val children: MutableList<Draft> = mutableListOf())
            val roots = mutableListOf<Draft>()
            val stack = ArrayDeque<Draft>()
            for (row in rows) {
                if (row.startsWith("scale\t")) continue
                val f = row.split('\t')
                val depth = f.getOrNull(0)?.toIntOrNull() ?: continue
                if (f.size < 9) continue
                val d = Draft(depth, f)
                while (stack.isNotEmpty() && stack.last().depth >= depth) stack.removeLast()
                if (stack.isEmpty()) roots += d else stack.last().children += d
                stack.addLast(d)
            }

            fun px(v: Double) = (v * scale).toInt()
            fun build(d: Draft, path: String): UiNode {
                val f = d.fields
                val (x, y, w, h) = rect(f[2]) ?: listOf(0.0, 0.0, 0.0, 0.0)
                val traits = f[6].toLongOrNull() ?: 0L
                val isElement = f[7] == "1"
                val control = f[8] == "1"
                val states = buildList {
                    if (traits and NOT_ENABLED != 0L) add("disabled")
                    if (control || traits and (BUTTON or LINK) != 0L) add("clickable")
                    if (traits and ADJUSTABLE != 0L) add("adjustable")
                    if (isElement) add("focusable")
                    if (traits and SELECTED != 0L) add("selected")
                    if (traits and HEADER != 0L) add("header")
                }
                return UiNode(
                    path = path,
                    className = f[1],
                    resourceId = f[5].ifEmpty { null },
                    text = f[3].ifEmpty { null },
                    contentDescription = f[4].ifEmpty { null },
                    hint = null,
                    packageName = null,
                    bounds = PxRect(px(x), px(y), px(x + w), px(y + h)),
                    states = states,
                    children = d.children.mapIndexed { i, c -> build(c, "$path.$i") },
                )
            }
            val tops = roots.mapIndexed { i, r -> build(r, "$i") }
            val screen = screenRect?.let { (x, y, w, h) -> PxRect(px(x), px(y), px(x + w), px(y + h)) } ?: PxRect(0, 0, 0, 0)
            val root = tops.singleOrNull() ?: UiNode("root", "Screen", null, null, null, null, null, screen, emptyList(), tops)
            return root to scale
        }
    }
}
