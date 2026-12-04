package dev.peekr.plugins

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import dev.peekr.core.PeekrPlugin
import dev.peekr.protocol.ExtraType
import dev.peekr.protocol.LaunchRequest
import dev.peekr.protocol.Methods
import dev.peekr.protocol.PeekrProtocol
import dev.peekr.protocol.Plugins
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull

/**
 * Opens one of the app's own screens from the desktop, with extras. Over adb only exported screens can
 * be opened; from inside the app, private ones work too. (Android may block it while the app is in
 * the background, so the desktop asks to bring the app to the front first.)
 */
internal class LaunchPlugin(private val context: Context) : PeekrPlugin {
    override val id = Plugins.LAUNCH

    override fun handle(method: String, payload: JsonElement): JsonElement = when (method) {
        Methods.LAUNCH_ACTIVITY -> {
            val request = PeekrProtocol.fromPayload<LaunchRequest>(payload)
            val intent = Intent().apply {
                component = ComponentName(context.packageName, request.activity)
                request.action?.let { action = it }
                request.data?.let { data = Uri.parse(it) }
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                request.extras.forEach { e ->
                    when (e.type) {
                        ExtraType.STRING -> putExtra(e.key, e.value)
                        ExtraType.INT -> putExtra(e.key, e.value.trim().toInt())
                        ExtraType.LONG -> putExtra(e.key, e.value.trim().toLong())
                        ExtraType.BOOLEAN -> putExtra(e.key, e.value.trim().toBooleanStrict())
                        ExtraType.FLOAT -> putExtra(e.key, e.value.trim().toFloat())
                        ExtraType.DOUBLE -> putExtra(e.key, e.value.trim().toDouble())
                    }
                }
            }
            context.startActivity(intent)
            JsonNull
        }
        else -> super.handle(method, payload)
    }
}
