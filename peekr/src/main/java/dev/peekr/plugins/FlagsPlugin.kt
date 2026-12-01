package dev.peekr.plugins

import dev.peekr.core.PeekrPlugin
import dev.peekr.protocol.FlagDefinition
import dev.peekr.protocol.FlagDefinitionList
import dev.peekr.protocol.Methods
import dev.peekr.protocol.PeekrProtocol
import dev.peekr.protocol.Plugins
import kotlinx.serialization.json.JsonElement
import java.util.concurrent.ConcurrentHashMap

/**
 * Remembers every flag the app has read through [dev.peekr.PeekrFlags], so the desktop can list
 * them without a file. The overrides themselves live in SharedPreferences (FeatureFlags), which the
 * desktop edits through the Preferences plugin.
 */
internal class FlagsPlugin : PeekrPlugin {
    override val id = Plugins.FLAGS

    private val seen = ConcurrentHashMap<String, FlagDefinition>()

    fun register(flag: FlagDefinition) {
        seen.putIfAbsent(flag.key, flag)
    }

    override fun handle(method: String, payload: JsonElement): JsonElement = when (method) {
        Methods.FLAGS_LIST -> PeekrProtocol.toPayload(FlagDefinitionList(seen.values.sortedBy { it.key }))
        else -> super.handle(method, payload)
    }
}
