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
                "-o", "expr -l objc -- @import UIKit",
                "-o", "expr -l objc -O -- $SNIPPET",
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
         * The snippet, one statement per line (joined into one line for lldb). It prints "scale" and then
         * one tab-separated line per view or element: depth, class, x, y, width, height (in points,
         * screen coordinates), text, accessibility label, identifier, comma-separated traits.
         */
        private val SNIPPET = """
            NSMutableString *o = [NSMutableString stringWithString:@"PEEKR-BEGIN\n"];
            UIScreen *screen = UIScreen.mainScreen;
            [o appendFormat:@"scale\t%f\t%f\t%f\n", screen.scale, screen.bounds.size.width, screen.bounds.size.height];
            NSString *(^clean)(id) = ^NSString *(id s) { if (![s isKindOfClass:NSString.class]) return @""; return [[[(NSString *)s stringByReplacingOccurrencesOfString:@"\t" withString:@" "] stringByReplacingOccurrencesOfString:@"\n" withString:@" "] stringByReplacingOccurrencesOfString:@"\r" withString:@" "]; };
            NSString *(^traits)(id, BOOL) = ^NSString *(id e, BOOL control) { NSMutableArray *t = [NSMutableArray array]; UIAccessibilityTraits tr = [e accessibilityTraits]; if (control || (tr & UIAccessibilityTraitButton)) [t addObject:@"button"]; if (tr & UIAccessibilityTraitLink) [t addObject:@"link"]; if (tr & UIAccessibilityTraitSelected) [t addObject:@"selected"]; if (tr & UIAccessibilityTraitNotEnabled) [t addObject:@"notEnabled"]; if (tr & UIAccessibilityTraitAdjustable) [t addObject:@"adjustable"]; if (tr & UIAccessibilityTraitHeader) [t addObject:@"header"]; if ([e isAccessibilityElement]) [t addObject:@"element"]; return [t componentsJoinedByString:@","]; };
            void (^line)(int, NSString *, CGRect, NSString *, NSString *, NSString *, NSString *) = ^(int d, NSString *cls, CGRect r, NSString *text, NSString *label, NSString *ident, NSString *flags) { [o appendFormat:@"%d\t%@\t%.1f\t%.1f\t%.1f\t%.1f\t%@\t%@\t%@\t%@\n", d, cls, r.origin.x, r.origin.y, r.size.width, r.size.height, clean(text), clean(label), clean(ident), flags]; };
            NSString *(^identOf)(id) = ^NSString *(id e) { return [e respondsToSelector:@selector(accessibilityIdentifier)] ? [e accessibilityIdentifier] : @""; };
            __block void (^element)(id, int);
            __block void (^walk)(UIView *, int);
            element = ^(id e, int d) { line(d, NSStringFromClass([e class]), [e accessibilityFrame], @"", [e accessibilityLabel], identOf(e), traits(e, NO)); NSArray *kids = [e respondsToSelector:@selector(accessibilityElements)] ? [e accessibilityElements] : nil; if (kids.count > 0 && kids.count < 300) for (id k in kids) if (![k isKindOfClass:UIView.class]) element(k, d + 1); };
            walk = ^(UIView *v, int d) { if (v.hidden || v.alpha < 0.01 || v.window == nil) return; CGRect r = [v convertRect:v.bounds toCoordinateSpace:v.window.screen.coordinateSpace]; NSString *text = @""; if ([v isKindOfClass:UILabel.class]) text = ((UILabel *)v).text; else if ([v isKindOfClass:UITextField.class]) text = ((UITextField *)v).text.length ? ((UITextField *)v).text : ((UITextField *)v).placeholder; else if ([v isKindOfClass:UITextView.class]) text = ((UITextView *)v).text; else if ([v isKindOfClass:UIButton.class]) text = [(UIButton *)v currentTitle]; BOOL control = [v isKindOfClass:UIControl.class] && ((UIControl *)v).enabled; line(d, NSStringFromClass(v.class), r, text, v.accessibilityLabel, v.accessibilityIdentifier, traits(v, control)); for (UIView *s in v.subviews) walk(s, d + 1); NSArray *kids = v.accessibilityElements; if (kids.count > 0 && kids.count < 300) for (id k in kids) if (![k isKindOfClass:UIView.class]) element(k, d + 1); };
            for (UIScene *scene in UIApplication.sharedApplication.connectedScenes) if ([scene isKindOfClass:UIWindowScene.class]) for (UIWindow *w in ((UIWindowScene *)scene).windows) walk(w, 0);
            [o appendString:@"PEEKR-END"];
            o;
        """.trimIndent().lines().joinToString(" ") { it.trim() }

        /** Builds the element tree from the snippet's lines; coordinates become screenshot pixels. */
        fun parse(body: String): Pair<UiNode, Double> {
            val rows = body.lines().filter { it.isNotBlank() }
            val header = rows.firstOrNull { it.startsWith("scale\t") }?.split('\t')
            val scale = header?.getOrNull(1)?.toDoubleOrNull() ?: 2.0
            val screenW = header?.getOrNull(2)?.toDoubleOrNull() ?: 0.0
            val screenH = header?.getOrNull(3)?.toDoubleOrNull() ?: 0.0

            class Draft(val depth: Int, val fields: List<String>, val children: MutableList<Draft> = mutableListOf())
            val roots = mutableListOf<Draft>()
            val stack = ArrayDeque<Draft>()
            for (row in rows) {
                if (row.startsWith("scale\t")) continue
                val f = row.split('\t')
                val depth = f.getOrNull(0)?.toIntOrNull() ?: continue
                if (f.size < 10) continue
                val d = Draft(depth, f)
                while (stack.isNotEmpty() && stack.last().depth >= depth) stack.removeLast()
                if (stack.isEmpty()) roots += d else stack.last().children += d
                stack.addLast(d)
            }

            fun px(v: String) = ((v.toDoubleOrNull() ?: 0.0) * scale).toInt()
            fun build(d: Draft, path: String): UiNode {
                val f = d.fields
                val x = px(f[2]); val y = px(f[3]); val w = px(f[4]); val h = px(f[5])
                val flags = f[9].split(',').filter { it.isNotEmpty() }.toSet()
                val states = buildList {
                    if ("notEnabled" in flags) add("disabled")
                    if ("button" in flags || "link" in flags) add("clickable")
                    if ("adjustable" in flags) add("adjustable")
                    if ("element" in flags) add("focusable")
                    if ("selected" in flags) add("selected")
                    if ("header" in flags) add("header")
                }
                return UiNode(
                    path = path,
                    className = f[1],
                    resourceId = f[8].ifEmpty { null },
                    text = f[6].ifEmpty { null },
                    contentDescription = f[7].ifEmpty { null },
                    hint = null,
                    packageName = null,
                    bounds = PxRect(x, y, x + w, y + h),
                    states = states,
                    children = d.children.mapIndexed { i, c -> build(c, "$path.$i") },
                )
            }
            val tops = roots.mapIndexed { i, r -> build(r, "$i") }
            val screen = PxRect(0, 0, (screenW * scale).toInt(), (screenH * scale).toInt())
            val root = tops.singleOrNull() ?: UiNode("root", "Screen", null, null, null, null, null, screen, emptyList(), tops)
            return root to scale
        }
    }
}
