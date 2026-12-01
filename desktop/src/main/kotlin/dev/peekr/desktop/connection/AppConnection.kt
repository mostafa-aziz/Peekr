package dev.peekr.desktop.connection

import dev.peekr.protocol.CrashList
import dev.peekr.protocol.DatabaseList
import dev.peekr.protocol.Envelope
import dev.peekr.protocol.PrefEdit
import dev.peekr.protocol.QueryRequest
import dev.peekr.protocol.QueryResult
import dev.peekr.protocol.Hello
import dev.peekr.protocol.LogEntry
import dev.peekr.protocol.Methods
import dev.peekr.protocol.MockRule
import dev.peekr.protocol.MockRuleId
import dev.peekr.protocol.MockRuleList
import dev.peekr.protocol.NetworkConditions
import dev.peekr.protocol.NetworkReplay
import dev.peekr.protocol.NetworkRequest
import dev.peekr.protocol.NetworkResponse
import dev.peekr.protocol.PeekrProtocol
import dev.peekr.protocol.Plugins
import dev.peekr.protocol.PrefFile
import dev.peekr.protocol.PrefFileList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicLong

data class NetworkCall(val request: NetworkRequest, val response: NetworkResponse? = null)

class PeekrRequestException(message: String) : Exception(message)

/** One WebSocket connection to one app process (with the Peekr SDK) on one device. */
class AppConnection(
    override val key: String,
    override val serial: String,
    val devicePort: Int,
    val localPort: Int,
    private val client: OkHttpClient,
    private val scope: CoroutineScope,
) : AppTarget {
    enum class Status { CONNECTING, CONNECTED, DISCONNECTED }

    private val _status = MutableStateFlow(Status.CONNECTING)
    val status: StateFlow<Status> = _status.asStateFlow()

    private val _hello = MutableStateFlow<Hello?>(null)
    val hello: StateFlow<Hello?> = _hello.asStateFlow()

    override val packageName: String get() = _hello.value?.packageName.orEmpty()
    override val hasSdk = true
    private val _title = MutableStateFlow("Connecting…")
    override val title: StateFlow<String> = _title.asStateFlow()
    private val _subtitle = MutableStateFlow(serial)
    override val subtitle: StateFlow<String> = _subtitle.asStateFlow()
    private val _alive = MutableStateFlow(false)
    override val isAlive: StateFlow<Boolean> = _alive.asStateFlow()

    private val _logs = MutableStateFlow<List<LogEntry>>(emptyList())
    override val logs: StateFlow<List<LogEntry>> = _logs.asStateFlow()

    private val _network = MutableStateFlow<List<NetworkCall>>(emptyList())
    val network: StateFlow<List<NetworkCall>> = _network.asStateFlow()

    private val _prefs = MutableStateFlow<List<PrefFile>>(emptyList())
    override val prefs: StateFlow<List<PrefFile>> = _prefs.asStateFlow()

    private val _mocks = MutableStateFlow<List<MockRule>>(emptyList())
    val mocks: StateFlow<List<MockRule>> = _mocks.asStateFlow()

    /** Null until loaded, and stays null for SDKs older than 0.6 (no network conditions). */
    private val _conditions = MutableStateFlow<NetworkConditions?>(null)
    val conditions: StateFlow<NetworkConditions?> = _conditions.asStateFlow()

    /** A rule pre-filled from a captured call ("Mock this"), waiting for the Mocks screen to open it. */
    val mockDraft = MutableStateFlow<MockRule?>(null)

    // High-volume events are queued and flushed to the UI in batches.
    private val pendingLogs = ConcurrentLinkedQueue<LogEntry>()
    private val calls = LinkedHashMap<String, NetworkCall>()
    @Volatile private var networkDirty = false

    private val pending = ConcurrentHashMap<Long, CompletableDeferred<Envelope>>()
    private val nextId = AtomicLong(1)
    private var socket: WebSocket? = null
    private var flushJob: Job? = null

    val displayName: String
        get() = _hello.value?.appName ?: "Connecting…"

    suspend fun connectAndAwaitHello(timeoutMs: Long = 3_000): Boolean {
        connect()
        val result = withTimeoutOrNull(timeoutMs) { status.first { it != Status.CONNECTING } }
        if (result != Status.CONNECTED) {
            close()
            return false
        }
        return true
    }

    private fun connect() {
        val request = Request.Builder().url("ws://127.0.0.1:$localPort").build()
        socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                runCatching { onEnvelope(PeekrProtocol.decode(text)) }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = markDisconnected()

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = markDisconnected()
        })
        flushJob = scope.launch {
            while (isActive) {
                delay(120)
                flush()
            }
        }
    }

    private fun onEnvelope(envelope: Envelope) {
        if (envelope.method == PeekrProtocol.RESPONSE && envelope.id != null) {
            pending.remove(envelope.id)?.complete(envelope)
            return
        }
        when (envelope.plugin) {
            Plugins.CORE -> if (envelope.method == Methods.HELLO) {
                val hello = PeekrProtocol.fromPayload<Hello>(envelope.payload)
                _hello.value = hello
                _title.value = hello.appName
                _subtitle.value = "${hello.deviceModel} · API ${hello.sdkInt}"
                _status.value = Status.CONNECTED
                _alive.value = true
            }

            Plugins.LOGS -> if (envelope.method == Methods.LOG_ENTRY) {
                pendingLogs.add(PeekrProtocol.fromPayload(envelope.payload))
            }

            Plugins.NETWORK -> synchronized(calls) {
                when (envelope.method) {
                    Methods.NETWORK_REQUEST -> {
                        val request = PeekrProtocol.fromPayload<NetworkRequest>(envelope.payload)
                        calls[request.id] = NetworkCall(request)
                        while (calls.size > MAX_CALLS) calls.remove(calls.keys.first())
                    }

                    Methods.NETWORK_RESPONSE -> {
                        val response = PeekrProtocol.fromPayload<NetworkResponse>(envelope.payload)
                        calls[response.id]?.let { calls[response.id] = it.copy(response = response) }
                    }
                }
                networkDirty = true
            }

            Plugins.PREFERENCES -> if (envelope.method == Methods.PREFS_FILE_CHANGED) {
                val file = PeekrProtocol.fromPayload<PrefFile>(envelope.payload)
                _prefs.update { files ->
                    if (files.any { it.name == file.name }) files.map { if (it.name == file.name) file else it }
                    else (files + file).sortedBy { it.name }
                }
            }
        }
    }

    private fun flush() {
        if (pendingLogs.isNotEmpty()) {
            val drained = generateSequence { pendingLogs.poll() }.toList()
            _logs.update { (it + drained).takeLast(MAX_LOGS) }
        }
        if (networkDirty) {
            networkDirty = false
            _network.value = synchronized(calls) { calls.values.toList() }
        }
    }

    suspend fun request(plugin: String, method: String, payload: JsonElement = JsonNull): JsonElement {
        val ws = socket ?: throw PeekrRequestException("Not connected")
        if (_status.value != Status.CONNECTED) throw PeekrRequestException("App is disconnected")
        val id = nextId.getAndIncrement()
        val deferred = CompletableDeferred<Envelope>()
        pending[id] = deferred
        try {
            ws.send(PeekrProtocol.encode(Envelope(plugin, method, id, payload)))
            val response = withTimeout(15_000) { deferred.await() }
            response.error?.let { throw PeekrRequestException(it) }
            return response.payload
        } finally {
            pending.remove(id)
        }
    }

    suspend inline fun <reified T> call(plugin: String, method: String, payload: JsonElement = JsonNull): T =
        PeekrProtocol.fromPayload(request(plugin, method, payload))

    override suspend fun refreshPrefs() {
        _prefs.value = call<PrefFileList>(Plugins.PREFERENCES, Methods.PREFS_LIST).files
    }

    override suspend fun editPref(edit: PrefEdit) {
        request(Plugins.PREFERENCES, Methods.PREFS_EDIT, PeekrProtocol.toPayload(edit))
    }

    override val prefEditNote: String? = null

    override suspend fun listDatabases(): DatabaseList = call(Plugins.DATABASE, Methods.DB_LIST)

    override suspend fun query(database: String, sql: String): QueryResult =
        call(Plugins.DATABASE, Methods.DB_QUERY, PeekrProtocol.toPayload(QueryRequest(database, sql)))

    override val canWriteDatabase = true

    override suspend fun listCrashes(): CrashList = call(Plugins.CRASHES, Methods.CRASHES_LIST)

    /** Runs a captured request again inside the app; the new call arrives like any other. */
    suspend fun replay(requestId: String) {
        request(Plugins.NETWORK, Methods.NETWORK_REPLAY, PeekrProtocol.toPayload(NetworkReplay(requestId)))
    }

    override suspend fun clearCrashes() {
        request(Plugins.CRASHES, Methods.CRASHES_CLEAR)
    }

    suspend fun refreshMocks() = applyMocks(call(Plugins.MOCKS, Methods.MOCKS_LIST))

    suspend fun saveMock(rule: MockRule) = applyMocks(call(Plugins.MOCKS, Methods.MOCKS_SAVE, PeekrProtocol.toPayload(rule)))

    suspend fun deleteMock(id: String) =
        applyMocks(call(Plugins.MOCKS, Methods.MOCKS_DELETE, PeekrProtocol.toPayload(MockRuleId(id))))

    suspend fun setConditions(conditions: NetworkConditions) =
        applyMocks(call(Plugins.MOCKS, Methods.MOCKS_CONDITIONS, PeekrProtocol.toPayload(conditions)))

    private fun applyMocks(list: MockRuleList) {
        _mocks.value = list.rules
        _conditions.value = list.conditions
    }

    override fun clearLogs() {
        pendingLogs.clear()
        _logs.value = emptyList()
    }

    fun clearNetwork() {
        synchronized(calls) { calls.clear() }
        _network.value = emptyList()
    }

    private fun markDisconnected() {
        _status.value = Status.DISCONNECTED
        _alive.value = false
        pending.values.forEach { it.completeExceptionally(PeekrRequestException("Disconnected")) }
        pending.clear()
        flushJob?.cancel()
        flush()
    }

    override fun close() {
        socket?.close(1000, null)
        socket = null
        markDisconnected()
    }

    companion object {
        private const val MAX_LOGS = 20_000
        private const val MAX_CALLS = 2_000
    }
}
