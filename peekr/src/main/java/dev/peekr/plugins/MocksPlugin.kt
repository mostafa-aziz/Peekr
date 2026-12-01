package dev.peekr.plugins

import android.content.Context
import android.util.Log
import dev.peekr.core.PeekrPlugin
import dev.peekr.protocol.Methods
import dev.peekr.protocol.MockRule
import dev.peekr.protocol.MockRuleId
import dev.peekr.protocol.MockRuleList
import dev.peekr.protocol.PeekrProtocol
import dev.peekr.protocol.Plugins
import kotlinx.serialization.json.JsonElement
import java.io.File

/**
 * Holds the mock rules that [dev.peekr.PeekrInterceptor] serves. Rules are saved to the
 * app's private files so they survive restarts (and are logged at startup so an
 * active mock is never a silent surprise).
 */
internal class MocksPlugin(context: Context) : PeekrPlugin {
    override val id = Plugins.MOCKS

    private val file = File(context.filesDir, "peekr/mocks.json")

    @Volatile
    private var rules: List<MockRule> = load()

    init {
        val active = rules.count { it.enabled }
        if (active > 0) Log.w("Peekr", "$active network mock(s) active; responses for matching requests are fake")
    }

    /** First enabled rule matching the request, or null to go to the network. */
    fun match(method: String, url: String): MockRule? = rules.firstOrNull { it.matches(method, url) }

    override fun handle(method: String, payload: JsonElement): JsonElement {
        when (method) {
            Methods.MOCKS_LIST -> Unit
            Methods.MOCKS_SAVE -> {
                val rule = PeekrProtocol.fromPayload<MockRule>(payload)
                update { current ->
                    if (current.any { it.id == rule.id }) current.map { if (it.id == rule.id) rule else it }
                    else current + rule
                }
            }
            Methods.MOCKS_DELETE -> {
                val target = PeekrProtocol.fromPayload<MockRuleId>(payload).id
                update { current -> current.filterNot { it.id == target } }
            }
            else -> return super.handle(method, payload)
        }
        return PeekrProtocol.toPayload(MockRuleList(rules))
    }

    @Synchronized
    private fun update(change: (List<MockRule>) -> List<MockRule>) {
        val next = change(rules)
        file.parentFile?.mkdirs()
        file.writeText(PeekrProtocol.json.encodeToString(MockRuleList.serializer(), MockRuleList(next)))
        rules = next
    }

    private fun load(): List<MockRule> = runCatching {
        if (!file.isFile) return emptyList()
        PeekrProtocol.json.decodeFromString(MockRuleList.serializer(), file.readText()).rules
    }.getOrElse {
        Log.w("Peekr", "Could not read saved mocks; starting with none", it)
        emptyList()
    }
}
