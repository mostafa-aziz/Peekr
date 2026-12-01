# Peekr

A desktop debugging companion for Android apps, built as a lightweight replacement for Facebook's Flipper.

**[⬇ Install Peekr for Windows, macOS or Linux](INSTALL.md)**, a one-line install that keeps itself up to date.

- **Pure Kotlin/JVM SDK.** It has no `.so` files, so it's **16 KB page-size compatible** by construction. Flipper's native libraries (fbjni, folly) are what break it on 16 KB devices.
- **Debug-only.** Release builds use a no-op artifact with the same API.
- **Local only.** The SDK binds to `127.0.0.1` on the device, and the desktop app reaches it through `adb forward`. Nothing is exposed on the network.

The desktop app is packaged and auto-updated with [**Conveyor** by Hydraulic](https://www.hydraulic.dev/), which is free for open-source projects. Thanks, Hydraulic!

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

The libraries are published to **GitHub Packages** (private). GitHub requires a token even to *read* packages.

**1. Create a token.** Use a *classic* personal access token with the `read:packages` scope; fine-grained tokens don't work with the Maven registry. Put it in `~/.gradle/gradle.properties`, not in the project:

```properties
gpr.user=your-github-username
gpr.key=ghp_your_token_here
```

**2. Add the repository** in the app's `settings.gradle.kts`:

```kotlin
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        maven {
            url = uri("https://maven.pkg.github.com/mostafa-aziz/Peekr")
            credentials {
                username = providers.gradleProperty("gpr.user").get()
                password = providers.gradleProperty("gpr.key").get()
            }
            content { includeGroup("dev.peekr") }
        }
    }
}
```

**3. Add the dependencies:**

```kotlin
dependencies {
    debugImplementation("dev.peekr:peekr:0.1.0")
    releaseImplementation("dev.peekr:peekr-noop:0.1.0")
}
```

On CI, set `gpr.user`/`gpr.key` with `-P` flags or the `ORG_GRADLE_PROJECT_gpr.user` / `ORG_GRADLE_PROJECT_gpr.key` environment variables.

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

## Installing the desktop app

Step-by-step instructions for Windows and macOS are in **[INSTALL.md](INSTALL.md)**. In short: download Peekr from **[mostafa-aziz.github.io/Peekr/download.html](https://mostafa-aziz.github.io/Peekr/download.html)**. Installed copies check for updates every time they start and update themselves, so there's nothing to reinstall. Packaging and updates are by [Conveyor](https://www.hydraulic.dev/).

The app is self-signed rather than signed with a paid certificate, so the download page gives each platform a one-line install command:
- **Windows:** the command trusts Peekr's certificate and then installs it. This needs admin rights once. Without admin, use the `.zip`, which doesn't auto-update.
- **macOS:** the command installs Peekr into Applications without the Gatekeeper prompt.
- **Linux:** use the `.deb` or the tarball.

If you installed Peekr 0.1.x from an `.msi`, uninstall it first (Settings → Apps → Peekr). Newer versions use a different, self-updating package format.

## Running from source

```bash
# Desktop app
./gradlew :desktop:run

# Sample app on a connected device/emulator
./gradlew :sample:installDebug
```

The desktop app finds `adb` through `ANDROID_HOME`/`ANDROID_SDK_ROOT`, the default SDK location or `PATH`. It polls for devices every 2 seconds and connects to any app running the SDK. Several apps and devices can be connected at the same time.

For a quick local executable without Conveyor, run `./gradlew :desktop:createDistributable`. The output lands in `desktop/build/compose/binaries/main/app/Peekr/`. It needs `jpackage`, which Android Studio's bundled JDK doesn't include, so Gradle downloads a Temurin 21 JDK for this the first time.

## CI and releases

- **CI** (`.github/workflows/ci.yml`) runs on every push to `main` and on every PR. It runs the full build (compile, lint, unit tests), then `scripts/check-16kb.sh`, which fails if a sample APK contains any `.so` or fails `zipalign -P 16`. It also checks that release builds contain no Peekr code.
- **Release** (`.github/workflows/release.yml`) runs when you push a tag:

  ```bash
  git tag v0.2.0 && git push origin v0.2.0
  ```

  It publishes `dev.peekr:peekr`, `peekr-noop` and `peekr-protocol` at that version to GitHub Packages. It also packages the desktop app for every platform with [Conveyor](https://www.hydraulic.dev/), on one Linux runner, and publishes it to GitHub Releases plus the `gh-pages` download page. Installed copies update on their next launch. Don't tag pre-releases: every installed copy updates to whatever the latest release is.

### One-time setup: the signing key

Every update must be signed with the same **root key**, so generate it once and keep it safe. **If it's lost, installed copies can't receive updates and everyone has to reinstall.**

1. Install Conveyor from [its download page](https://downloads.hydraulic.dev/conveyor/download.html) and run this in a normal terminal. When it asks for a passphrase, press Enter for none:

   ```bash
   conveyor keys generate
   ```

   It prints where it saved `defaults.conf`. That file holds the key as `app.signing-key = "..."`.
2. Add the repository secret `CONVEYOR_SIGNING_KEY` (Settings → Secrets and variables → Actions, or run `gh secret set CONVEYOR_SIGNING_KEY`, which prompts for the value). Use the value of `app.signing-key`, without the quotes.
3. Back up `defaults.conf`, e.g. in a password manager. Never commit it. Without a passphrase, the key in that file is all anyone needs to sign Peekr updates.

Building with Conveyor on Windows needs Developer Mode, because Conveyor uses symlinks. CI builds on Linux, so you don't need it for releases.

To test publishing locally: `./gradlew publishToMavenLocal` (artifacts land in `~/.m2/repository/dev/peekr`).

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

## License

Copyright 2026 Mostafa Salah Aziz

Licensed under the [Apache License, Version 2.0](LICENSE). You may not use this project except in compliance with the License. Unless required by applicable law or agreed to in writing, software distributed under the License is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND.

Desktop packaging and updates are by [Conveyor](https://www.hydraulic.dev/) from Hydraulic Software, used under its free license for open-source projects.
