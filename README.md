# Peekr

A desktop debugging companion for Android apps, built as a lightweight replacement for Facebook's Flipper.

- **Pure Kotlin/JVM SDK.** It has no `.so` files, so it's **16 KB page-size compatible** by construction. Flipper's native libraries (fbjni, folly) are what break it on 16 KB devices.
- **Debug-only.** Release builds use a no-op artifact with the same API.
- **Local only.** The SDK binds to `127.0.0.1` on the device, and the desktop app reaches it through `adb forward`. Nothing is exposed on the network.

## Plugins

| Plugin | What it does |
|---|---|
| **Logs** | Streams the app's own logcat output (`Log.*`, Timber, system messages for your process). You can filter by level and text. |
| **Network** | Shows OkHttp requests and responses: headers, pretty-printed JSON bodies, timing and size. Sensitive headers are redacted. |
| **Mocks** | Serves canned responses (status, headers, JSON body, optional delay) instead of calling the network. Rules match on method plus URL (contains, exact or regex). "Mock this" on any captured request pre-fills a rule, and mocked calls are tagged **MOCK** in Network. Rules are stored on the device and survive restarts. |
| **Database** | Browses every SQLite/Room database, has a table viewer and a SQL console (reads and writes). |
| **Preferences** | Shows a live view of all SharedPreferences files. You can edit, add and delete keys. |
| **Crashes** | Records Java/Kotlin crashes (after chaining to existing handlers like Crashlytics). On API 30+ it also records ANRs and native crashes from `ApplicationExitInfo`. |

### Device toggles

These are device-wide settings changed over adb from the desktop, so they work with or without the SDK:

| Group | Toggles |
|---|---|
| Appearance | Dark theme, font size (0.85×–2×), bold text (API 31+), display size (density) |
| Connectivity | Airplane mode, Wi-Fi, mobile data |
| Developer | Animation speed (off–5×), show layout bounds, show taps |

The system font *family* can't be changed over adb on stock Android, because that's an OEM setting. Over wireless adb, turning off Wi-Fi or turning on airplane mode will disconnect Peekr.

## Project layout

```
protocol/     Shared wire format (Kotlin/JVM + kotlinx.serialization), used by both sides
peekr/        Android SDK: WebSocket server + plugins
peekr-noop/   Release stand-in with the same public API
desktop/      Compose for Desktop app
sample/       Demo app (OkHttp + Room) with a button per plugin
```

## Using it in an app

```kotlin
dependencies {
    debugImplementation(project(":peekr"))      // or the published artifact
    releaseImplementation(project(":peekr-noop"))
}
```

Peekr starts automatically through `androidx.startup`. For network capture, add the interceptor:

```kotlin
OkHttpClient.Builder()
    .addInterceptor(PeekrInterceptor())
    .build()
```

To pass a custom `PeekrConfig` (port, body size limit, redacted headers), first disable auto-start in your manifest:

```xml
<provider android:name="androidx.startup.InitializationProvider"
    android:authorities="${applicationId}.androidx-startup" tools:node="merge">
    <meta-data android:name="dev.peekr.PeekrInitializer" tools:node="remove" />
</provider>
```

Then call `Peekr.start(this, PeekrConfig(...))` in `Application.onCreate`.

## Running

```bash
# Desktop app
./gradlew :desktop:run

# Sample app on a connected device/emulator
./gradlew :sample:installDebug
```

The desktop app finds `adb` through `ANDROID_HOME`/`ANDROID_SDK_ROOT`, the default SDK location or `PATH`. It polls for devices every 2 seconds and connects to any app running the SDK. Several apps and devices can be connected at the same time.

To build a standalone app (`desktop/build/compose/binaries/main/app/Peekr/`) or an installer (MSI/DMG/DEB), run `./gradlew :desktop:createDistributable` or `:desktop:packageDistributionForCurrentOS`. Packaging needs `jpackage`, which Android Studio's bundled JDK doesn't include. Gradle downloads a Temurin 21 JDK for this the first time.

## Tests that need a device

Both tests are skipped unless you opt in. Both need a device or emulator running the sample app:

```bash
# Calls every plugin the way the desktop app does and prints what comes back
PEEKR_E2E=1 ./gradlew :desktop:test --tests '*EndToEndTest*'

# Creates a mock, checks the sample app receives it, that it survives a restart, and that deleting it restores the real API
PEEKR_E2E=1 ./gradlew :desktop:test --tests '*MocksEndToEndTest*'

# Flips every device toggle, checks the device reports it, then restores the original (USB/emulator only)
PEEKR_E2E=1 ./gradlew :desktop:test --tests '*DeviceControlsTest*'

# Renders the real desktop UI offscreen, clicks through every screen and saves PNGs
PEEKR_SCREENSHOTS=build/shots ./gradlew :desktop:test --tests '*ScreenshotTest*'
```

## How it works

```
Android app (debug)                                   Desktop (Compose)
┌──────────────────────────────┐   adb forward     ┌──────────────────────────┐
│ WebSocket server 127.0.0.1   │◄─────────────────►│ DeviceManager (adb poll) │
│ :8765..8769                  │   JSON envelopes  │ AppConnection per app    │
│ plugins + ring buffers       │                   │ one screen per plugin    │
└──────────────────────────────┘                   └──────────────────────────┘
```

Each message is an `Envelope(plugin, method, id?, payload, error?)`:
- **Events** go from device to desktop and have no `id`.
- **Requests** go from desktop to device and carry an `id`.
- **Responses** come back with `method = "response"` and the same `id`.

Events from before the desktop connects are kept in ring buffers and replayed when it connects.

### Adding a plugin

1. Add models and method names to `protocol/`.
2. Implement `PeekrPlugin` in `peekr/src/main/java/dev/peekr/plugins/` and register it in `Peekr.start`.
3. Add a screen in `desktop/.../ui/screens/` and an entry in the `Screen` enum.

## Verifying 16 KB compatibility

```bash
./gradlew :sample:assembleDebug
zipalign -c -P 16 -v 4 sample/build/outputs/apk/debug/sample-debug.apk
```

The sample APK contains no `lib/` directory at all.
