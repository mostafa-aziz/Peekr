package dev.peekr.desktop.connection

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** A push that couldn't be delivered: what went wrong in plain words, what to do, and simctl's own output. */
class PushFailedException(val title: String, val hint: String?, val details: String?) : Exception(
    listOfNotNull(title, hint).joinToString(" "),
)

/** The result of checking a payload before sending: [error] blocks sending, [warnings] don't. */
data class PayloadCheck(val error: String?, val warnings: List<String>) {
    val ok get() = error == null
}

/** Checks push payloads before they're sent and explains failures in plain language. */
object PushPayloads {
    /** Apple's limit for a push payload. */
    const val MAX_BYTES = 4096

    fun check(payload: String): PayloadCheck {
        if (payload.isBlank()) return PayloadCheck("The payload is empty. Pick a template or write a JSON object.", emptyList())
        val root = try {
            Json.parseToJsonElement(payload)
        } catch (e: Exception) {
            return PayloadCheck(describeJsonError(payload, e.message.orEmpty()), emptyList())
        }
        if (root !is JsonObject) {
            return PayloadCheck("The payload must be a JSON object, like { \"aps\": { \"alert\": \"Hello\" } }.", emptyList())
        }
        // The parser accepts unquoted text ('Hi' or Hi); iOS doesn't.
        unquotedText(root)?.let { text ->
            val at = location(payload, payload.indexOf(text))
            return PayloadCheck("$at: Text must be in double quotes: \"${text.trim('\'')}\" instead of $text.", emptyList())
        }

        val warnings = buildList {
            val aps = root["aps"]
            when {
                aps == null -> add("There's no \"aps\" dictionary, so iOS won't show anything. Put alert, badge and sound inside \"aps\": { … }; your own keys go next to it.")
                aps !is JsonObject -> add("\"aps\" should be a dictionary: \"aps\": { \"alert\": \"Hello\" }.")
            }
            val bytes = payload.toByteArray().size
            if (bytes > MAX_BYTES) {
                add("The payload is ${"%.1f".format(bytes / 1024.0)} KB. Apple's limit is 4 KB, so a real push this size would be rejected.")
            }
        }
        return PayloadCheck(null, warnings)
    }

    /** "Line 4, column 5: A comma is missing between two values." from the parser's message. */
    internal fun describeJsonError(payload: String, message: String): String {
        // The parser points just past the opening quote of the value it tripped on; point at the quote.
        val offset = Regex("""at offset (\d+)""").find(message)?.groupValues?.get(1)?.toIntOrNull()
            ?.let { if (it > 0 && payload.getOrNull(it - 1) == '"') it - 1 else it }
            // For a trailing comma, point at the comma itself.
            ?.let { if ("Trailing comma" in message) payload.lastIndexOf(',', it).takeIf { c -> c >= 0 } ?: it else it }
        val endOfInput = offset == null || offset >= payload.trimEnd().length
        val reason = when {
            "Trailing comma" in message -> "Remove the comma before the closing bracket: JSON doesn't allow a comma after the last item."
            "Expected quotation mark" in message -> "Names and text must be in double quotes, like \"alert\"."
            endOfInput && ("end of the object" in message || "end of the array" in message || "end of the input" in message) ->
                "The payload ends too early: a closing } or ] is missing."
            "end of the object or comma" in message || "end of the array or comma" in message -> "A comma is missing between two values."
            "end of the input" in message -> "The payload ends too early."
            else -> message.substringAfter(": ").substringBefore(" at path").substringBefore(" | ").trim().ifEmpty { "This isn't valid JSON." }
        }
        return if (offset == null || endOfInput) reason else "${location(payload, offset)}: $reason"
    }

    /** "Line 3, column 12" for a character offset (both 1-based, as editors show them). */
    internal fun location(text: String, offset: Int): String {
        val before = text.substring(0, offset.coerceIn(0, text.length))
        val line = before.count { it == '\n' } + 1
        val column = before.length - (before.lastIndexOf('\n') + 1) + 1
        return "Line $line, column $column"
    }

    private fun unquotedText(element: JsonElement): String? = when (element) {
        is JsonObject -> element.values.firstNotNullOfOrNull(::unquotedText)
        is JsonArray -> element.firstNotNullOfOrNull(::unquotedText)
        is JsonPrimitive -> element.content.takeIf {
            !element.isString && it != "true" && it != "false" && it != "null" && it.toDoubleOrNull() == null
        }
    }

    /**
     * Turns `simctl push` output into a [PushFailedException], or null when it reports no error.
     * simctl's errors start with a generic line ("An error was encountered processing the command
     * (domain=…, code=…):"); the reason is on the lines after it.
     */
    fun explainFailure(output: String, appName: String): PushFailedException? {
        val reasons = SimctlOutput.errorReasons(output) ?: return null
        val text = (reasons.joinToString(" ") + " " + output).lowercase()
        val details = output.trim().ifEmpty { null }
        val (title, hint) = when {
            "shutdown" in text || "not booted" in text || "current state" in text ->
                "The Simulator isn't running." to "Boot it from Xcode or the Simulator app, then send again."
            "invalid device" in text ->
                "This Simulator isn't available anymore." to "It may have been deleted or erased. Pick a Simulator that's running."
            "not installed" in text || "unknown application" in text || "no such app" in text ||
                ("bundle" in text && ("not found" in text || "invalid" in text || "unknown" in text)) ->
                "$appName isn't installed on this Simulator." to "Run it from Xcode once, then send again."
            "json" in text || "correct format" in text || "3840" in text ->
                "The Simulator couldn't read the payload." to "Check it for a missing comma, quote or bracket."
            "aps" in text ->
                "The payload needs an \"aps\" dictionary." to "Put alert, badge and sound inside \"aps\": { … }."
            "too large" in text || "exceeds" in text || "size" in text ->
                "The payload is too large." to "Apple limits push payloads to 4 KB."
            "timed out" in text || "timeout" in text ->
                "The Simulator didn't respond in time." to "It may still be starting up. Try again in a moment."
            else -> "The Simulator couldn't deliver the push." to reasons.joinToString(" ").ifEmpty { null }
        }
        return PushFailedException(title, hint, details)
    }
}

/** Reading simctl's output. */
object SimctlOutput {
    private val GENERIC = Regex("""^An error was encountered processing the command.*$""", RegexOption.IGNORE_CASE)
    private val UNDERLYING = Regex("""^Underlying error.*$""", RegexOption.IGNORE_CASE)
    private val DOMAIN = Regex("""\s*\(domain=[^)]*\)\s*:?""")

    /**
     * The lines that explain an error, without simctl's generic header and "(domain=…, code=…)" noise,
     * or null when [output] doesn't report an error.
     */
    fun errorReasons(output: String): List<String>? {
        val lines = output.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val failed = lines.any { it.contains("error", true) || it.startsWith("Invalid") || it.contains("Usage:") }
        if (!failed) return null
        if (lines.any { it.contains("Usage:") }) {
            val reason = lines.firstOrNull { !it.contains("Usage:") && !GENERIC.matches(it) }
            return listOf(reason?.let { "simctl didn't accept the command: $it" } ?: "simctl didn't accept the command.")
        }
        return lines
            .filterNot { GENERIC.matches(it) || UNDERLYING.matches(it) }
            .map { it.replace(DOMAIN, "").removePrefix("error:").removePrefix("Error:").trim().trimEnd(':') }
            .filter { it.isNotEmpty() }
            .distinct()
    }

    /** One readable sentence for any failed simctl command, or null when it succeeded. */
    fun errorMessage(output: String): String? =
        errorReasons(output)?.joinToString(" ")?.ifEmpty { "simctl reported an error: ${output.trim().lines().first()}" }
}
