package dev.peekr

import android.content.Context
import okhttp3.Interceptor
import okhttp3.Response

/** Release stand-in: same public API as the real `peekr` artifact, does nothing. */
data class PeekrConfig(
    val port: Int = 8765,
    val captureLogcat: Boolean = true,
    val maxBodyBytes: Long = 256L * 1024,
    val redactedHeaders: Set<String> = emptySet(),
)

object Peekr {
    val isRunning: Boolean get() = false

    @JvmStatic
    @JvmOverloads
    @Suppress("UNUSED_PARAMETER")
    fun start(context: Context, config: PeekrConfig = PeekrConfig()) = Unit

    @JvmStatic
    fun stop() = Unit
}

class PeekrInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response = chain.proceed(chain.request())
}
