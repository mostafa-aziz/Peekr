package dev.peekr.plugins

import android.content.Context
import dev.peekr.core.PeekrPlugin
import dev.peekr.protocol.Methods
import dev.peekr.protocol.PeekrProtocol
import dev.peekr.protocol.Plugins
import dev.peekr.protocol.WorkCancel
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import java.util.UUID
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

/**
 * Cancels WorkManager work from the desktop. The desktop lists and runs work over adb; cancelling
 * has to go through WorkManager itself, or it would schedule the job again on the next launch.
 * WorkManager is called by reflection so the SDK doesn't add it to apps that don't use it.
 */
internal class WorkPlugin(private val context: Context) : PeekrPlugin {
    override val id = Plugins.WORK

    override fun handle(method: String, payload: JsonElement): JsonElement = when (method) {
        Methods.WORK_CANCEL -> {
            cancel(UUID.fromString(PeekrProtocol.fromPayload<WorkCancel>(payload).id))
            JsonNull
        }
        else -> super.handle(method, payload)
    }

    private fun cancel(id: UUID) {
        val workManager = try {
            Class.forName("androidx.work.WorkManager")
        } catch (_: ClassNotFoundException) {
            error("This app doesn't include WorkManager")
        }
        val instance = workManager.getMethod("getInstance", Context::class.java).invoke(null, context)
        val operation = workManager.getMethod("cancelWorkById", UUID::class.java).invoke(instance, id)
        // Operation.getResult() is a ListenableFuture; wait so the desktop's refresh sees the new state.
        // (Looked up on the interface: the implementation class isn't public.)
        val result = Class.forName("androidx.work.Operation").getMethod("getResult").invoke(operation) as? Future<*>
        result?.get(5, TimeUnit.SECONDS)
    }
}
