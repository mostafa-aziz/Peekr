package dev.peekr.plugins

import dev.peekr.PeekrConfig
import dev.peekr.core.PeekrPlugin
import dev.peekr.core.PluginHost
import dev.peekr.core.RingBuffer
import dev.peekr.protocol.HttpHeader
import dev.peekr.protocol.Methods
import dev.peekr.protocol.NetworkReplay
import dev.peekr.protocol.NetworkRequest
import dev.peekr.protocol.NetworkResponse
import dev.peekr.protocol.PeekrProtocol
import dev.peekr.protocol.Plugins
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull

/** Receives calls captured by [dev.peekr.PeekrInterceptor] and streams them to the desktop. */
internal class NetworkPlugin(val config: PeekrConfig) : PeekrPlugin {
    override val id = Plugins.NETWORK

    private val buffer = RingBuffer<Pair<String, JsonElement>>(BUFFER_SIZE)
    @Volatile private var host: PluginHost? = null

    override fun onStart(host: PluginHost) {
        this.host = host
    }

    override fun onClientConnected(send: (String, JsonElement) -> Unit) {
        buffer.snapshot().forEach { (method, payload) -> send(method, payload) }
    }

    fun onRequest(request: NetworkRequest) = emit(Methods.NETWORK_REQUEST, PeekrProtocol.toPayload(request))

    fun onResponse(response: NetworkResponse) = emit(Methods.NETWORK_RESPONSE, PeekrProtocol.toPayload(response))

    fun redact(name: String, value: String): HttpHeader =
        if (config.redactedHeaders.any { it.equals(name, ignoreCase = true) }) HttpHeader(name, "██")
        else HttpHeader(name, value)

    // Request id -> "run it again". Plain functions, so this class never references OkHttp types
    // (apps without OkHttp still load it); the interceptor supplies `call.clone().enqueue(...)`.
    private val replayers = object : LinkedHashMap<String, () -> Unit>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, () -> Unit>?) = size > MAX_REPLAYABLE
    }

    fun rememberReplay(id: String, replay: () -> Unit) = synchronized(replayers) { replayers[id] = replay }

    override fun handle(method: String, payload: JsonElement): JsonElement = when (method) {
        Methods.NETWORK_REPLAY -> {
            val id = PeekrProtocol.fromPayload<NetworkReplay>(payload).id
            val replay = synchronized(replayers) { replayers[id] }
                ?: throw IllegalStateException("This request can no longer be replayed (only the last $MAX_REPLAYABLE can)")
            replay()
            JsonNull
        }
        else -> super.handle(method, payload)
    }

    private fun emit(method: String, payload: JsonElement) {
        buffer.add(method to payload)
        host?.broadcast(id, method, payload)
    }

    companion object {
        private const val BUFFER_SIZE = 1_000
        private const val MAX_REPLAYABLE = 200
    }
}
