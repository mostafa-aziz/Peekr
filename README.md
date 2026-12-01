# Peekr

A desktop debugging companion for Android apps: a lightweight, open-source replacement for Facebook's Flipper.

Inspect **logs, network calls, databases, preferences and crashes**, **mock API responses** with JSON, and flip **device settings** like dark mode and font size, all from one desktop app.

- **16 KB page-size compatible.** The Android SDK is pure Kotlin with no native `.so` files. Flipper's native libraries are what break it on 16 KB devices.
- **Debug-only.** Release builds use a no-op artifact with the same API, so no Peekr code ships to users.
- **Local only.** The SDK listens on `127.0.0.1` on the device, and the desktop app reaches it through adb. Nothing is exposed on the network.
- **Keeps itself up to date.** Install once; the desktop app updates itself on launch.

## Installation

### Windows

Open **PowerShell** and run:

```powershell
irm https://github.com/mostafa-aziz/Peekr/releases/latest/download/install.ps1 | iex
```

Windows asks once for admin permission, to trust Peekr's certificate. Click **Yes**, then open **Peekr** from the Start menu.

### macOS (Apple Silicon and Intel)

Open **Terminal** and run:

```bash
curl -L https://github.com/mostafa-aziz/Peekr/releases/latest/download/launch.mac | bash
```

Peekr installs itself into **Applications** and opens.

### Linux

Download the `.deb` or `.tar.gz` from the [latest release](https://github.com/mostafa-aziz/Peekr/releases/latest).

### Good to know

- **You need adb.** It comes with Android Studio. Without Android Studio, install [Platform-Tools](https://developer.android.com/tools/releases/platform-tools) and put them on your `PATH`.
- **Why the commands?** Peekr isn't signed with a paid Apple or Microsoft certificate, so the commands take care of the one-time trust step. Updates after that are automatic.
- **More help:** [INSTALL.md](INSTALL.md) has step-by-step instructions, installs without admin rights or Terminal, uninstalling, and troubleshooting. There's also a [download page](https://mostafa-aziz.github.io/Peekr/download.html).

## Features

| Plugin | What it does |
|---|---|
| **Logs** | Streams the app's logcat output (`Log.*`, Timber and system messages for your process), with level and text filters. |
| **Network** | Shows OkHttp requests and responses: headers, pretty-printed JSON bodies, timing and size. Sensitive headers are redacted. |
| **Mocks** | Serves canned responses (status, headers, JSON body, optional delay) instead of calling the network. Rules match on method plus URL (contains, exact or regex). **Mock this** on any captured request pre-fills a rule, and mocked calls are tagged **MOCK**. Rules are stored on the device and survive restarts. |
| **Database** | Browses every SQLite/Room database, with a table viewer and a SQL console for reads and writes. |
| **Preferences** | Shows a live view of all SharedPreferences files, where you can edit, add and delete keys. |
| **Crashes** | Records Java/Kotlin crashes, passing them on to existing handlers like Crashlytics. On API 30+ it also records ANRs and native crashes. |

**Device toggles** change device-wide settings over adb, so they work with any app, with or without the SDK:

| Group | Toggles |
|---|---|
| Appearance | Dark theme, font size (0.85×–2×), bold text (API 31+), display size |
| Connectivity | Airplane mode, Wi-Fi, mobile data |
| Developer | Animation speed (off–5×), show layout bounds, show taps |

Font *family* can't be changed over adb on stock Android, because it's a manufacturer setting. Over wireless adb, turning off Wi-Fi or turning on airplane mode will disconnect Peekr.

## Adding Peekr to your app

The SDK is published to **GitHub Packages**. GitHub requires a token to download packages, even from public repos.

**1. Create a token.** Create a [classic personal access token](https://github.com/settings/tokens/new) with only the `read:packages` scope. Fine-grained tokens don't work with GitHub's Maven registry. Put it in `~/.gradle/gradle.properties`, not in your project:

```properties
gpr.user=your-github-username
gpr.key=ghp_your_token_here
```

**2. Add the repository** in your app's `settings.gradle.kts`:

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

**3. Add the dependencies.** Use the [latest release](https://github.com/mostafa-aziz/Peekr/releases/latest) version:

```kotlin
dependencies {
    debugImplementation("dev.peekr:peekr:0.2.2")
    releaseImplementation("dev.peekr:peekr-noop:0.2.2")
}
```

**4. Capture network traffic** by adding the interceptor to your `OkHttpClient`:

```kotlin
OkHttpClient.Builder()
    .addInterceptor(PeekrInterceptor())
    .build()
```

That's it. Peekr starts automatically in debug builds. Run your app, open the desktop app, and it appears within a couple of seconds.

On CI, pass the token as `-Pgpr.user=… -Pgpr.key=…`, or as the environment variables `ORG_GRADLE_PROJECT_gpr.user` and `ORG_GRADLE_PROJECT_gpr.key`.

<details>
<summary>Custom configuration (port, body size limit, redacted headers)</summary>

Disable auto-start in your manifest:

```xml
<provider android:name="androidx.startup.InitializationProvider"
    android:authorities="${applicationId}.androidx-startup" tools:node="merge">
    <meta-data android:name="dev.peekr.PeekrInitializer" tools:node="remove" />
</provider>
```

Then start Peekr yourself in `Application.onCreate`:

```kotlin
Peekr.start(this, PeekrConfig(maxBodyBytes = 1_000_000, redactedHeaders = setOf("Authorization", "X-Api-Key")))
```
</details>

## How it works

```
Android app (debug build)                              Peekr desktop app
┌──────────────────────────────┐   adb forward     ┌──────────────────────────┐
│ WebSocket server 127.0.0.1   │◄─────────────────►│ finds devices via adb    │
│ ports 8765–8769              │   JSON messages   │ one connection per app   │
│ plugins + replay buffers     │                   │ one screen per plugin    │
└──────────────────────────────┘                   └──────────────────────────┘
```

Each message is an `Envelope(plugin, method, id?, payload, error?)`:
- **Events** go from device to desktop and have no `id`.
- **Requests** go from desktop to device and carry an `id`.
- **Responses** come back with `method = "response"` and the same `id`.

Events from before the desktop connects are buffered on the device and replayed when it connects.

## Development

```
protocol/     Shared message format (Kotlin/JVM + kotlinx.serialization), used by both sides
peekr/        Android SDK: WebSocket server + plugins
peekr-noop/   Release stand-in with the same public API
desktop/      Compose for Desktop app
sample/       Demo app (OkHttp + Room) with a button per plugin
```

```bash
./gradlew :desktop:run              # run the desktop app from source
./gradlew :sample:installDebug      # install the sample app on a device/emulator
./gradlew build                     # compile, lint and unit tests for everything
```

**Adding a plugin:**
1. Add models and method names to `protocol/`.
2. Implement `PeekrPlugin` in `peekr/src/main/java/dev/peekr/plugins/` and register it in `Peekr.start`.
3. Add a screen in `desktop/.../ui/screens/` and an entry in the `Screen` enum.

**Device tests** are skipped unless you opt in. They need a device or emulator running the sample app:

```bash
PEEKR_E2E=1 ./gradlew :desktop:test --tests '*EndToEndTest*'         # every plugin, like the desktop app
PEEKR_E2E=1 ./gradlew :desktop:test --tests '*MocksEndToEndTest*'    # mock served, persists, removable
PEEKR_E2E=1 ./gradlew :desktop:test --tests '*DeviceControlsTest*'   # flips every toggle, then restores it (USB/emulator only)
PEEKR_SCREENSHOTS=build/shots ./gradlew :desktop:test --tests '*ScreenshotTest*'   # renders every screen to PNGs
```

**16 KB check:** `scripts/check-16kb.sh <apk>…` fails if an APK contains native libraries or fails `zipalign -P 16`. CI runs it on the sample APKs.

## Releasing

Push a version tag:

```bash
git tag v0.3.0 && git push origin v0.3.0
```

The [release workflow](.github/workflows/release.yml) then:
1. publishes `dev.peekr:peekr`, `peekr-noop` and `peekr-protocol` at that version to GitHub Packages;
2. packages the desktop app for every platform with [Conveyor](https://www.hydraulic.dev/), on one Linux runner, and publishes it to GitHub Releases and the download page. Installed copies update on their next launch.

Every tag reaches all users on their next launch, so don't tag work-in-progress builds. [CI](.github/workflows/ci.yml) runs the build, lint, unit tests and the 16 KB check on every push and pull request.

<details>
<summary>One-time setup: the signing key</summary>

Every desktop update must be signed with the same root key. **If it's lost, installed copies can't update and everyone has to reinstall,** so back it up.

1. Install [Conveyor](https://downloads.hydraulic.dev/conveyor/download.html) and run `conveyor keys generate` in a terminal. It saves the key in `defaults.conf` as `app.signing-key = "…"`.
2. Add the value, without the quotes, as the repository secret `CONVEYOR_SIGNING_KEY` (Settings → Secrets and variables → Actions).
3. Back up `defaults.conf`, e.g. in a password manager, and never commit it.

Building with Conveyor locally on Windows needs Developer Mode, because it uses symlinks. Releases build on Linux in CI, so you don't need it there.
</details>

## License

Copyright 2026 Mostafa Salah Aziz. Licensed under the [Apache License, Version 2.0](LICENSE).

The desktop app is packaged and auto-updated with [Conveyor](https://www.hydraulic.dev/) by Hydraulic Software, used under its free license for open-source projects. Thanks, Hydraulic!
