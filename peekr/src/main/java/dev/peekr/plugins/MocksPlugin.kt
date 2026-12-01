package dev.peekr.plugins

import android.content.Context
import android.util.Log
import dev.peekr.core.PeekrPlugin
import dev.peekr.protocol.Methods
import dev.peekr.protocol.MockRule
import dev.peekr.protocol.MockRuleId
import dev.peekr.protocol.MockRuleList
import dev.peekr.protocol.NetworkConditions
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
    private var saved: MockRuleList = load()
    private val rules: List<MockRule> get() = saved.rules

    /** Slow, flaky or offline simulation; null or disabled means the real network. */
    val conditions: NetworkConditions? get() = saved.conditions

    init {
        val active = rules.count { it.enabled }
        if (active > 0) Log.w("Peekr", "$active network mock(s) active; responses for matching requests are fake")
        conditions?.takeIf { it.enabled && !it.isNoop }?.let {
            Log.w("Peekr", "Network conditions active: delay=${it.delayMs}ms, failures=${it.failurePercent}%, offline=${it.offline}")
        }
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
            Methods.MOCKS_CONDITIONS -> {
                val next = PeekrProtocol.fromPayload<NetworkConditions>(payload)
                write(
                    saved.copy(
                        conditions = next.copy(
                            failurePercent = next.failurePercent.coerceIn(0, 100),
                            delayMs = next.delayMs.coerceIn(0, 120_000),
                        ),
                    ),
                )
            }
            else -> return super.handle(method, payload)
        }
        return PeekrProtocol.toPayload(saved.copy(conditions = saved.conditions ?: NetworkConditions()))
    }

    @Synchronized
    private fun update(change: (List<MockRule>) -> List<MockRule>) = write(saved.copy(rules = change(rules)))

    @Synchronized
    private fun write(next: MockRuleList) {
        file.parentFile?.mkdirs()
        file.writeText(PeekrProtocol.json.encodeToString(MockRuleList.serializer(), next))
        saved = next
    }

    private fun load(): MockRuleList = runCatching {
        if (!file.isFile) return MockRuleList(emptyList())
        PeekrProtocol.json.decodeFromString(MockRuleList.serializer(), file.readText())
    }.getOrElse {
        Log.w("Peekr", "Could not read saved mocks; starting with none", it)
        MockRuleList(emptyList())
    }
}
