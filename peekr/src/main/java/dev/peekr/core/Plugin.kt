package dev.peekr.core

import kotlinx.serialization.json.JsonElement

/** Lets a plugin push events to every connected desktop client. */
internal interface PluginHost {
    fun broadcast(plugin: String, method: String, payload: JsonElement)
}

internal interface PeekrPlugin {
    val id: String

    /** Called once when the server starts. */
    fun onStart(host: PluginHost) {}

    /** Called when a desktop client connects; replay buffered events through [send]. */
    fun onClientConnected(send: (method: String, payload: JsonElement) -> Unit) {}

    /** Handle a request from the desktop. Throw to send back an error. */
    fun handle(method: String, payload: JsonElement): JsonElement =
        throw UnsupportedOperationException("$id does not support '$method'")

    fun onStop() {}
}

/** Thread-safe fixed-size buffer used to replay events to late-connecting clients. */
internal class RingBuffer<T>(private val capacity: Int) {
    private val items = ArrayDeque<T>(capacity)

    @Synchronized
    fun add(item: T) {
        if (items.size == capacity) items.removeFirst()
        items.addLast(item)
    }

    @Synchronized
    fun snapshot(): List<T> = items.toList()

    @Synchronized
    fun clear() = items.clear()
}
