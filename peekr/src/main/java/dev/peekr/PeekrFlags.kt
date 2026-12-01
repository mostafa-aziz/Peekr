package dev.peekr

import android.content.SharedPreferences
import dev.peekr.plugins.FlagsPlugin
import dev.peekr.protocol.FlagDefinition
import dev.peekr.protocol.FlagType

/**
 * Feature-flag overrides from the Peekr desktop app. Wrap your normal flag lookup:
 *
 * ```
 * val enabled = PeekrFlags.boolean("new_checkout", default = remoteConfig.getBoolean("new_checkout"))
 * ```
 *
 * Returns the override set in Peekr when there is one, otherwise [default]. Each call also tells
 * Peekr the flag exists, so it shows up in the Feature flags screen without importing a file.
 * Overrides apply immediately (read the flag again to pick one up). In release builds the
 * `peekr-noop` artifact always returns [default].
 */
object PeekrFlags {
    @Volatile internal var overrides: SharedPreferences? = null
    @Volatile internal var registry: FlagsPlugin? = null

    @JvmStatic
    @JvmOverloads
    fun boolean(key: String, default: Boolean, description: String = ""): Boolean =
        read(key, FlagType.BOOLEAN, default.toString(), description)?.trim()?.lowercase()?.toBooleanStrictOrNull() ?: default

    @JvmStatic
    @JvmOverloads
    fun string(key: String, default: String, description: String = ""): String =
        read(key, FlagType.STRING, default, description) ?: default

    @JvmStatic
    @JvmOverloads
    fun number(key: String, default: Double, description: String = ""): Double =
        read(key, FlagType.NUMBER, default.toString(), description)?.trim()?.toDoubleOrNull() ?: default

    /** True when Peekr currently overrides [key]. */
    @JvmStatic
    fun isOverridden(key: String): Boolean = overrides?.contains(key) == true

    private fun read(key: String, type: FlagType, default: String, description: String): String? {
        registry?.register(FlagDefinition(key, type, default, description))
        // Overrides are stored as strings (see FeatureFlags); anything else is ignored.
        return runCatching { overrides?.getString(key, null) }.getOrNull()
    }
}
