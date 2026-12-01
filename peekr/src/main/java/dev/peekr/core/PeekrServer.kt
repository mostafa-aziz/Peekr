package dev.peekr.core

import android.content.Context
import android.os.Build
import android.util.Log
import dev.peekr.protocol.Envelope
import dev.peekr.protocol.Hello
import dev.peekr.protocol.Methods
import dev.peekr.protocol.PeekrProtocol
import dev.peekr.protocol.Plugins
import kotlinx.serialization.json.JsonElement
import org.java_websocket.WebSocket
import org.java_websocket.handshake.ClientHandshake
import org.java_websocket.server.WebSocketServer
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.util.concurrent.Executors

/**
 * WebSocket server bound to the loopback interface only. The desktop reaches it
 * through `adb forward`, so nothing is exposed on the network.
 */
internal class PeekrServer private constructor(
    private val context: Context,
    address: InetSocketAddress,
    private val plugins: List<PeekrPlugin>,
) : WebSocketServer(address), PluginHost {

    private val pluginsById = plugins.associateBy { it.id }
    private val requestExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "peekr-requests").apply { isDaemon = true }
    }

    init {
        isReuseAddr = true
        isDaemon = true
        connectionLostTimeout = 30
    }

    override fun onStart() {
        Log.i(TAG, "Peekr listening on ${address.hostString}:${address.port}")
    }

    override fun onOpen(conn: WebSocket, handshake: ClientHandshake) {
        conn.sendEnvelope(Envelope(Plugins.CORE, Methods.HELLO, payload = PeekrProtocol.toPayload(hello())))
        plugins.forEach { plugin ->
            plugin.onClientConnected { method, payload ->
                conn.sendEnvelope(Envelope(plugin.id, method, payload = payload))
            }
        }
    }

    override fun onMessage(conn: WebSocket, message: String) {
        val request = try {
            PeekrProtocol.decode(message)
        } catch (t: Throwable) {
            Log.w(TAG, "Dropping malformed frame", t)
            return
        }
        val id = request.id ?: return
        requestExecutor.execute {
            val response = try {
                val plugin = pluginsById[request.plugin]
                    ?: throw IllegalArgumentException("Unknown plugin '${request.plugin}'")
                Envelope(request.plugin, PeekrProtocol.RESPONSE, id, plugin.handle(request.method, request.payload))
            } catch (t: Throwable) {
                Envelope(request.plugin, PeekrProtocol.RESPONSE, id, error = t.message ?: t.javaClass.simpleName)
            }
            if (conn.isOpen) conn.sendEnvelope(response)
        }
    }

    override fun onClose(conn: WebSocket, code: Int, reason: String?, remote: Boolean) = Unit

    override fun onError(conn: WebSocket?, ex: Exception) {
        Log.w(TAG, "Peekr socket error", ex)
    }

    override fun broadcast(plugin: String, method: String, payload: JsonElement) {
        if (connections.isEmpty()) return
        broadcast(PeekrProtocol.encode(Envelope(plugin, method, payload = payload)))
    }

    fun shutdown() {
        plugins.forEach { runCatching { it.onStop() } }
        requestExecutor.shutdownNow()
        runCatching { stop(1000) }
    }

    private fun WebSocket.sendEnvelope(envelope: Envelope) {
        runCatching { send(PeekrProtocol.encode(envelope)) }
    }

    private fun hello(): Hello {
        val pm = context.packageManager
        @Suppress("DEPRECATION")
        val versionName = runCatching { pm.getPackageInfo(context.packageName, 0).versionName }.getOrNull()
        return Hello(
            protocolVersion = PeekrProtocol.VERSION,
            appName = context.applicationInfo.loadLabel(pm).toString(),
            packageName = context.packageName,
            versionName = versionName,
            deviceModel = Build.MODEL,
            manufacturer = Build.MANUFACTURER,
            sdkInt = Build.VERSION.SDK_INT,
            plugins = plugins.map { it.id },
        )
    }

    companion object {
        private const val TAG = "Peekr"

        fun start(context: Context, basePort: Int, plugins: List<PeekrPlugin>): PeekrServer {
            val loopback = InetAddress.getByName("127.0.0.1")
            val port = (basePort until basePort + PeekrProtocol.PORT_RANGE).firstOrNull { isFree(loopback, it) }
                ?: error("No free port in $basePort..${basePort + PeekrProtocol.PORT_RANGE - 1}")
            val server = PeekrServer(context, InetSocketAddress(loopback, port), plugins)
            plugins.forEach { it.onStart(server) }
            server.start()
            return server
        }

        private fun isFree(address: InetAddress, port: Int): Boolean = try {
            ServerSocket().use { it.reuseAddress = true; it.bind(InetSocketAddress(address, port)) }
            true
        } catch (_: Exception) {
            false
        }
    }
}
