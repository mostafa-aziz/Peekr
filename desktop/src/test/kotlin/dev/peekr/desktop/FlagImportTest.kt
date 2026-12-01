package dev.peekr.desktop

import dev.peekr.desktop.flags.FlagImport
import dev.peekr.protocol.FlagType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/** Plain unit tests: run everywhere, no device needed. */
class FlagImportTest {

    @Test
    fun firebaseRemoteConfigTemplate() {
        val template = """
            {
              "conditions": [ { "name": "ios", "expression": "device.os == 'ios'" } ],
              "parameters": {
                "new_checkout": { "defaultValue": { "value": "false" }, "valueType": "BOOLEAN", "description": "Redesigned checkout" },
                "app_defaults": { "defaultValue": { "useInAppDefault": true }, "valueType": "STRING" }
              },
              "parameterGroups": {
                "Home": {
                  "description": "Home screen",
                  "parameters": {
                    "max_items": { "defaultValue": { "value": "20" }, "valueType": "NUMBER",
                                   "conditionalValues": { "ios": { "value": "10" } } },
                    "banner_config": { "defaultValue": { "value": "{\"color\":\"red\"}" }, "valueType": "JSON" }
                  }
                }
              },
              "version": { "versionNumber": "42" }
            }
        """.trimIndent()
        val flags = FlagImport.parse(template).associateBy { it.key }
        assertEquals(4, flags.size)
        assertEquals(FlagType.BOOLEAN, flags.getValue("new_checkout").type)
        assertEquals("false", flags.getValue("new_checkout").defaultValue)
        assertEquals("Redesigned checkout", flags.getValue("new_checkout").description)
        assertNull(flags.getValue("app_defaults").defaultValue, "in-app defaults are unknown to Peekr")
        assertEquals(FlagType.NUMBER, flags.getValue("max_items").type)
        assertEquals("20", flags.getValue("max_items").defaultValue)
        assertEquals("Home", flags.getValue("max_items").group)
        assertEquals(FlagType.STRING, flags.getValue("banner_config").type, "JSON values are edited as text")
    }

    @Test
    fun peekrFormat() {
        val file = """
            { "flags": [
                { "key": "new_checkout", "type": "boolean", "default": true, "description": "Checkout v2", "group": "Checkout" },
                { "name": "welcome_title", "type": "string", "defaultValue": "Hello" },
                { "key": "max_items", "default": 20 }
            ] }
        """.trimIndent()
        val flags = FlagImport.parse(file).associateBy { it.key }
        assertEquals("true", flags.getValue("new_checkout").defaultValue)
        assertEquals("Checkout", flags.getValue("new_checkout").group)
        assertEquals(FlagType.STRING, flags.getValue("welcome_title").type)
        assertEquals(FlagType.NUMBER, flags.getValue("max_items").type, "type inferred from the default")
    }

    @Test
    fun plainMapAndArray() {
        val map = FlagImport.parse("""{ "dark_launch": false, "retries": 3, "title": "Hi" }""").associateBy { it.key }
        assertEquals(FlagType.BOOLEAN, map.getValue("dark_launch").type)
        assertEquals(FlagType.NUMBER, map.getValue("retries").type)
        assertEquals(FlagType.STRING, map.getValue("title").type)
        assertEquals(1, FlagImport.parse("""[ { "key": "a", "type": "bool" } ]""").size)
    }

    @Test
    fun rejectsFilesWithoutFlags() {
        assertFailsWith<IllegalArgumentException> { FlagImport.parse("""{ "flags": [] }""") }
    }
}
