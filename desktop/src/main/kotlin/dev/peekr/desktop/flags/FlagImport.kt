package dev.peekr.desktop.flags

import dev.peekr.protocol.FlagDefinition
import dev.peekr.protocol.FlagType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

/**
 * Reads flag definitions from a JSON file. Recognised formats:
 *
 * 1. Firebase Remote Config template (`firebase remoteconfig:get -o template.json`):
 *    `{ "parameters": { "key": { "defaultValue": { "value": "true" }, "valueType": "BOOLEAN" } },
 *       "parameterGroups": { "Group": { "parameters": { … } } } }`
 * 2. Peekr's own format (a list, or wrapped in `"flags"`):
 *    `{ "flags": [ { "key": "new_checkout", "type": "boolean", "default": false, "description": "…", "group": "…" } ] }`
 * 3. A plain map of defaults: `{ "new_checkout": false, "max_items": 20, "welcome_title": "Hi" }`
 */
object FlagImport {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parse(text: String): List<FlagDefinition> {
        val root = json.parseToJsonElement(text)
        val flags = when {
            root is JsonObject && ("parameters" in root || "parameterGroups" in root) -> firebase(root)
            root is JsonArray -> root.mapNotNull { (it as? JsonObject)?.let(::peekrFlag) }
            root is JsonObject && root["flags"] is JsonArray -> (root["flags"] as JsonArray).mapNotNull { (it as? JsonObject)?.let(::peekrFlag) }
            root is JsonObject -> root.mapNotNull { (key, value) -> plainFlag(key, value) }
            else -> emptyList()
        }
        require(flags.isNotEmpty()) { "No feature flags found in this file" }
        return flags.distinctBy { it.key }.sortedWith(compareBy({ it.group.lowercase() }, { it.key.lowercase() }))
    }

    // ---- Firebase Remote Config ----

    private fun firebase(root: JsonObject): List<FlagDefinition> {
        val ungrouped = (root["parameters"] as? JsonObject)?.mapNotNull { (key, p) -> firebaseParam(key, p as? JsonObject, group = "") }.orEmpty()
        val grouped = (root["parameterGroups"] as? JsonObject)?.flatMap { (group, g) ->
            ((g as? JsonObject)?.get("parameters") as? JsonObject)?.mapNotNull { (key, p) -> firebaseParam(key, p as? JsonObject, group) }.orEmpty()
        }.orEmpty()
        return ungrouped + grouped
    }

    private fun firebaseParam(key: String, p: JsonObject?, group: String): FlagDefinition? {
        p ?: return null
        val default = p["defaultValue"] as? JsonObject
        // "useInAppDefault": the app decides the default, so Peekr doesn't know it.
        val value = (default?.get("value") as? JsonPrimitive)?.content
        val type = when (p.str("valueType")?.uppercase()) {
            "BOOLEAN" -> FlagType.BOOLEAN
            "NUMBER" -> FlagType.NUMBER
            "STRING", "JSON" -> FlagType.STRING
            else -> value?.let(::inferType) ?: FlagType.STRING
        }
        return FlagDefinition(key, type, value, p.str("description").orEmpty(), group)
    }

    // ---- Peekr format ----

    private fun peekrFlag(o: JsonObject): FlagDefinition? {
        val key = o.str("key") ?: o.str("name") ?: return null
        val default = o["default"] ?: o["defaultValue"] ?: o["value"]
        val defaultString = default?.takeUnless { it is JsonNull }?.let { (it as? JsonPrimitive)?.content ?: it.toString() }
        val type = o.str("type")?.let(::parseType) ?: defaultString?.let(::inferType) ?: FlagType.BOOLEAN
        return FlagDefinition(key, type, defaultString, o.str("description").orEmpty(), o.str("group").orEmpty())
    }

    private fun plainFlag(key: String, value: JsonElement): FlagDefinition? {
        val primitive = value as? JsonPrimitive ?: return null
        val type = when {
            primitive.isString -> FlagType.STRING
            primitive.booleanOrNull != null -> FlagType.BOOLEAN
            primitive.doubleOrNull != null -> FlagType.NUMBER
            else -> FlagType.STRING
        }
        return FlagDefinition(key, type, primitive.content)
    }

    private fun parseType(s: String): FlagType? = when (s.lowercase()) {
        "boolean", "bool" -> FlagType.BOOLEAN
        "number", "int", "integer", "long", "double", "float" -> FlagType.NUMBER
        "string", "text", "json" -> FlagType.STRING
        else -> null
    }

    private fun inferType(value: String): FlagType = when {
        value.equals("true", true) || value.equals("false", true) -> FlagType.BOOLEAN
        value.toDoubleOrNull() != null -> FlagType.NUMBER
        else -> FlagType.STRING
    }

    private fun JsonObject.str(key: String) = (this[key] as? JsonPrimitive)?.takeIf { it.isString || it.content != "null" }?.content
}
