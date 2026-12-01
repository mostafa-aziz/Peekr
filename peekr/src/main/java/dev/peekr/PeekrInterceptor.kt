package dev.peekr

import android.util.Log
import dev.peekr.protocol.MockRule
import dev.peekr.protocol.NetworkConditions
import dev.peekr.protocol.NetworkRequest
import dev.peekr.protocol.NetworkResponse
import okhttp3.Headers
import okhttp3.Interceptor
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlin.random.Random
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Add as an application interceptor:
 * `OkHttpClient.Builder().addInterceptor(PeekrInterceptor())`
 *
 * The `peekr-noop` artifact ships a pass-through class with the same name for release builds.
 */
class PeekrInterceptor : Interceptor {

    @Throws(IOException::class)
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val plugin = Peekr.network ?: return chain.proceed(request)
        val maxBytes = plugin.config.maxBodyBytes

        val id = UUID.randomUUID().toString()
        val startNs = System.nanoTime()
        val startMs = System.currentTimeMillis()

        runCatching { plugin.onRequest(captureRequest(id, startMs, request, maxBytes, plugin::redact)) }
        // Replaying clones the call on the app's own client, so it goes through every interceptor (auth, Peekr) again.
        val call = chain.call()
        plugin.rememberReplay(id) { call.clone().enqueue(IgnoreResult) }

        var rule: MockRule? = null
        var mocked: Response? = null
        val response = try {
            Peekr.mocks?.conditions?.takeIf { it.appliesTo(request.url.toString()) }?.let(::simulateConditions)
            rule = Peekr.mocks?.match(request.method, request.url.toString())
            mocked = rule?.let { buildMockResponse(request, it) }
            mocked ?: chain.proceed(request)
        } catch (e: IOException) {
            plugin.onResponse(
                NetworkResponse(
                    id = id,
                    timestamp = System.currentTimeMillis(),
                    durationMs = elapsedMs(startNs),
                    error = "${e.javaClass.simpleName}: ${e.message}",
                ),
            )
            throw e
        }

        runCatching {
            val body = response.body
            val contentType = body?.contentType()
            val (text, size, truncated) = if (body == null) {
                Triple(null, 0L, false)
            } else if (!isProbablyText(contentType)) {
                val length = body.contentLength()
                Triple("<binary ${contentType ?: ""} ${if (length >= 0) "$length bytes" else ""}>".trim(), length, false)
            } else {
                val peeked = response.peekBody(maxBytes)
                val bytes = peeked.bytes()
                val fullLength = body.contentLength()
                Triple(
                    String(bytes, contentType?.charset() ?: Charsets.UTF_8),
                    if (fullLength >= 0) fullLength else bytes.size.toLong(),
                    bytes.size.toLong() >= maxBytes,
                )
            }
            plugin.onResponse(
                NetworkResponse(
                    id = id,
                    timestamp = System.currentTimeMillis(),
                    durationMs = elapsedMs(startNs),
                    code = response.code,
                    message = response.message,
                    protocol = response.protocol.toString(),
                    headers = response.headers.toList(plugin::redact),
                    body = text,
                    bodySize = size,
                    bodyTruncated = truncated,
                    mockRuleId = if (mocked != null) rule?.id else null,
                ),
            )
        }
        return response
    }

    /** Waits and/or fails the way [conditions] says; returns normally to let the request continue. */
    private fun simulateConditions(conditions: NetworkConditions) {
        if (conditions.offline) throw UnknownHostException("Peekr: simulated offline (Network conditions)")
        if (conditions.delayMs > 0) {
            try {
                Thread.sleep(conditions.delayMs)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw InterruptedIOException("Canceled during the simulated delay")
            }
        }
        if (conditions.failurePercent > 0 && Random.nextInt(100) < conditions.failurePercent) {
            throw SocketTimeoutException("Peekr: simulated failure (${conditions.failurePercent}% of requests fail)")
        }
    }

    /** A synthetic response for [rule]; null (go to the network) if the rule's headers are invalid. */
    private fun buildMockResponse(request: Request, rule: MockRule): Response? {
        val response = try {
            val headers = Headers.Builder().apply { rule.headers.forEach { add(it.name.trim(), it.value.trim()) } }.build()
            val now = System.currentTimeMillis()
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(rule.statusCode)
                .message(reasonPhrase(rule.statusCode))
                .headers(headers)
                .body(rule.body.toResponseBody(headers["Content-Type"]?.toMediaTypeOrNull()))
                .sentRequestAtMillis(now)
                .receivedResponseAtMillis(now + rule.delayMs)
                .build()
        } catch (e: IllegalArgumentException) {
            Log.w("Peekr", "Mock '${rule.name.ifBlank { rule.urlPattern }}' is invalid, using the network: ${e.message}")
            return null
        }
        if (rule.delayMs > 0) Thread.sleep(rule.delayMs)
        return response
    }

    private fun reasonPhrase(code: Int) = when (code) {
        200 -> "OK"
        201 -> "Created"
        202 -> "Accepted"
        204 -> "No Content"
        301 -> "Moved Permanently"
        302 -> "Found"
        304 -> "Not Modified"
        400 -> "Bad Request"
        401 -> "Unauthorized"
        403 -> "Forbidden"
        404 -> "Not Found"
        409 -> "Conflict"
        422 -> "Unprocessable Entity"
        429 -> "Too Many Requests"
        500 -> "Internal Server Error"
        502 -> "Bad Gateway"
        503 -> "Service Unavailable"
        504 -> "Gateway Timeout"
        else -> "Mocked"
    }

    private fun captureRequest(
        id: String,
        timestamp: Long,
        request: Request,
        maxBytes: Long,
        redact: (String, String) -> dev.peekr.protocol.HttpHeader,
    ): NetworkRequest {
        val body = request.body
        var text: String? = null
        var size = 0L
        var truncated = false
        if (body != null) {
            size = body.contentLength()
            when {
                body.isDuplex() || body.isOneShot() -> text = "<streaming body not captured>"
                !isProbablyText(body.contentType()) -> text = "<binary ${body.contentType() ?: ""} $size bytes>"
                else -> {
                    val buffer = Buffer()
                    body.writeTo(buffer)
                    if (size < 0) size = buffer.size
                    truncated = buffer.size > maxBytes
                    text = buffer.readString(minOf(buffer.size, maxBytes), body.contentType()?.charset() ?: Charsets.UTF_8)
                }
            }
        }
        val headers = request.headers.toList(redact).toMutableList()
        body?.contentType()?.let { if (request.header("Content-Type") == null) headers += redact("Content-Type", it.toString()) }
        return NetworkRequest(
            id = id,
            timestamp = timestamp,
            method = request.method,
            url = request.url.toString(),
            headers = headers,
            body = text,
            bodySize = size,
            bodyTruncated = truncated,
        )
    }

    private fun Headers.toList(redact: (String, String) -> dev.peekr.protocol.HttpHeader) =
        (0 until size).map { redact(name(it), value(it)) }

    private fun elapsedMs(startNs: Long) = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNs)

    private fun isProbablyText(type: MediaType?): Boolean {
        if (type == null) return true
        if (type.type == "text") return true
        val sub = type.subtype.lowercase()
        return listOf("json", "xml", "html", "x-www-form-urlencoded", "javascript", "graphql", "plain")
            .any { sub.contains(it) }
    }
}

/** Replayed calls show up in Peekr's Network screen; the app doesn't need their results. */
private object IgnoreResult : okhttp3.Callback {
    override fun onFailure(call: okhttp3.Call, e: IOException) = Unit
    override fun onResponse(call: okhttp3.Call, response: Response) = response.close()
}
