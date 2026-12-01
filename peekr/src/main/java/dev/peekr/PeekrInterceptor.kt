package dev.peekr

import dev.peekr.protocol.NetworkRequest
import dev.peekr.protocol.NetworkResponse
import okhttp3.Headers
import okhttp3.Interceptor
import okhttp3.MediaType
import okhttp3.Request
import okhttp3.Response
import okio.Buffer
import java.io.IOException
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

        val response = try {
            chain.proceed(request)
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
                ),
            )
        }
        return response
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
