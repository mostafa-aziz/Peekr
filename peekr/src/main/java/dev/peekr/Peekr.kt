package dev.peekr

import android.content.Context
import android.util.Log
import androidx.startup.Initializer
import dev.peekr.core.PeekrServer
import dev.peekr.plugins.CrashesPlugin
import dev.peekr.plugins.FlagsPlugin
import dev.peekr.plugins.DatabasePlugin
import dev.peekr.plugins.LogsPlugin
import dev.peekr.plugins.MocksPlugin
import dev.peekr.plugins.NetworkPlugin
import dev.peekr.plugins.PreferencesPlugin
import dev.peekr.plugins.WorkPlugin
import dev.peekr.plugins.LaunchPlugin
import dev.peekr.protocol.FeatureFlags
import dev.peekr.protocol.PeekrProtocol

data class PeekrConfig(
    /** First port to try; Peekr walks up [PeekrProtocol.PORT_RANGE] ports if it is taken. */
    val port: Int = PeekrProtocol.DEFAULT_PORT,
    /** Stream this process's logcat output to the desktop. */
    val captureLogcat: Boolean = true,
    /** Request/response bodies larger than this are truncated. */
    val maxBodyBytes: Long = 256L * 1024,
    /** Header values that are replaced with "██" before leaving the device. */
    val redactedHeaders: Set<String> = setOf("Authorization", "Cookie", "Set-Cookie", "Proxy-Authorization"),
)

/**
 * Entry point. Started automatically through androidx.startup in debug builds.
 * To pass a custom [PeekrConfig], remove `dev.peekr.PeekrInitializer` from the
 * merged manifest and call [start] yourself from `Application.onCreate`.
 */
object Peekr {
    private const val TAG = "Peekr"

    @Volatile
    private var server: PeekrServer? = null

    @Volatile
    internal var network: NetworkPlugin? = null
        private set

    @Volatile
    internal var mocks: MocksPlugin? = null
        private set

    internal var config: PeekrConfig = PeekrConfig()
        private set

    val isRunning: Boolean get() = server != null

    @JvmStatic
    @JvmOverloads
    @Synchronized
    fun start(context: Context, config: PeekrConfig = PeekrConfig()) {
        if (server != null) return
        val app = context.applicationContext
        this.config = config

        val networkPlugin = NetworkPlugin(config)
        val mocksPlugin = MocksPlugin(app)
        val flagsPlugin = FlagsPlugin()
        val plugins = listOf(
            LogsPlugin(config),
            networkPlugin,
            mocksPlugin,
            flagsPlugin,
            DatabasePlugin(app),
            PreferencesPlugin(app),
            CrashesPlugin(app),
            WorkPlugin(app),
            LaunchPlugin(app),
        )
        try {
            server = PeekrServer.start(app, config.port, plugins)
            network = networkPlugin
            mocks = mocksPlugin
            PeekrFlags.overrides = app.getSharedPreferences(FeatureFlags.ANDROID_PREFS_FILE, Context.MODE_PRIVATE)
            PeekrFlags.registry = flagsPlugin
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to start Peekr", t)
        }
    }

    @JvmStatic
    @Synchronized
    fun stop() {
        server?.shutdown()
        server = null
        network = null
        mocks = null
        PeekrFlags.registry = null
    }
}

class PeekrInitializer : Initializer<Unit> {
    override fun create(context: Context) = Peekr.start(context)
    override fun dependencies(): List<Class<out Initializer<*>>> = emptyList()
}
