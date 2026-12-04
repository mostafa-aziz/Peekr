# Peekr

A desktop debugging companion for **Android and iOS** apps: a lightweight, open-source replacement for Facebook's Flipper.

Inspect **logs, network calls, databases, preferences and crashes**, **mock API responses** with JSON, and flip **device settings** like dark mode and font size, all from one desktop app.

**No setup needed to start:** open Peekr, run any debug build of your app on an Android emulator or phone (or an iOS Simulator on a Mac), and it shows up. On Android, add the small SDK later to unlock network inspection and mocks.

- **Works with any debuggable app.** Logs, crashes, databases, preferences and device toggles work over plain adb, no code changes needed.
- **16 KB page-size compatible.** The optional Android SDK is pure Kotlin with no native `.so` files. Flipper's native libraries are what break it on 16 KB devices.
- **Debug-only.** Release builds use a no-op artifact with the same API, so no Peekr code ships to users.
- **Local only.** The SDK listens on `127.0.0.1` on the device, and the desktop app reaches it through adb. Nothing is exposed on the network.
- **Keeps itself up to date.** Install once; the desktop app updates itself on launch.

![Peekr's Network screen: captured requests with a pretty-printed JSON body](docs/screenshots/network.png)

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

**Somewhere else?** This one asks where to install (press Enter for Applications, or type a folder such as `~/Tools`). Peekr keeps updating itself there:

```bash
curl -fsSL https://raw.githubusercontent.com/mostafa-aziz/Peekr/main/scripts/install-mac.sh | bash
```

### Linux

Download the `.deb` or `.tar.gz` from the [latest release](https://github.com/mostafa-aziz/Peekr/releases/latest).

### Good to know

- **You need adb.** It comes with Android Studio. Without Android Studio, install [Platform-Tools](https://developer.android.com/tools/releases/platform-tools) and put them on your `PATH`.
- **Why the commands?** Peekr isn't signed with a paid Apple or Microsoft certificate, so the commands take care of the one-time trust step. Updates after that are automatic.
- **More help:** [INSTALL.md](INSTALL.md) has step-by-step instructions, installs without admin rights or Terminal, uninstalling, and troubleshooting. There's also a [download page](https://mostafa-aziz.github.io/Peekr/download.html).
- **What's new:** [CHANGELOG.md](CHANGELOG.md) lists the changes in every release.

## Screenshots

| | |
|---|---|
| ![Logs](docs/screenshots/logs.png) **Logs**, filtered by level | ![Mocks](docs/screenshots/mocks.png) **Mocks**: a canned 503 for checkout |
| ![Feature flags](docs/screenshots/feature-flags.png) **Feature flags** with an override | ![Database](docs/screenshots/database.png) **Database**: browse tables, run SQL |
| ![Crashes](docs/screenshots/crashes.png) **Crashes**, the app's own frames highlighted | ![Device toggles](docs/screenshots/device-toggles.png) **Device toggles**: dark mode, font size, airplane mode… |
| ![Preferences](docs/screenshots/preferences.png) **Preferences**, edited live | ![App controls](docs/screenshots/app-controls.png) **App controls**: restart, clear data, permissions, language, TalkBack |
| ![Performance](docs/screenshots/performance.png) **Performance**: memory, CPU and janky frames | ![Side by side](docs/screenshots/side-by-side.png) **Side by side**: two apps or screens at once |
| ![Background work](docs/screenshots/background-work.png) **Background work**: WorkManager and JobScheduler, run now | ![Bug report](docs/screenshots/bug-report.png) **Bug report** opened from a `.peekr` file |
| ![Capture](docs/screenshots/capture.png) **Capture**: screenshots and recordings, saved where you choose | ![Layout inspector](docs/screenshots/layout-inspector.png) **Layout inspector**: elements, sizes in px and dp, accessibility check |
| ![Files](docs/screenshots/files.png) **Files**: the app's private files, previewed | ![Links & screens](docs/screenshots/links.png) **Links & screens**: deep links and any screen, with extras |

## Features

| Plugin | What it does | Without the SDK |
|---|---|---|
| **Logs** | Streams the app's logcat output (`Log.*`, Timber and system messages for your process), with level and text filters. | ✅ |
| **Network** | Shows OkHttp requests and responses: headers, pretty-printed JSON bodies, timing and size. Sensitive headers are redacted. **Replay** a request through the app, **copy it as cURL**, and search inside bodies. | ❌ needs the SDK |
| **Mocks** | Serves canned responses (status, headers, JSON body, optional delay) instead of calling the network. Rules match on method plus URL (contains, exact or regex). **Mock this** on any captured request pre-fills a rule, and mocked calls are tagged **MOCK**. Rules are stored on the device and survive restarts. **Network conditions** make requests slow (+2 s, +8 s or your own delay), flaky (a share of requests fail) or offline, for every URL or only matching ones. | ❌ needs the SDK |
| **Database** | Browses every SQLite/Room database, with a table viewer and a SQL console for reads and writes. | ✅ read-only |
| **Preferences** | Shows a live view of all SharedPreferences files, where you can edit, add and delete keys. | ✅ edits restart the app |
| **Crashes** | Records Java/Kotlin crashes, passing them on to existing handlers like Crashlytics. On API 30+ it also records ANRs and native crashes. | ✅ |
| **Performance** | Live charts of memory (PSS), CPU and janky frames, sampled every 2 s from outside the app. | ✅ |
| **Layout inspector** | The screen's element tree next to a screenshot. Click an element in the tree or on the screenshot to see its size and position (px and dp), id, text, content description and state (clickable, focused, disabled…). Search by text, id or class, or outline every element. Works for Views and Compose: it shows what Android's accessibility layer sees, so Compose elements appear with their text and descriptions. **Accessibility** lists problems on screen: tappable elements without a label, touch targets under 48 dp, and text with too little contrast. | ✅ |
| **Files** | The app's private data folder (`/data/data/<package>`): browse it, preview text and images, and open, download, upload or delete files. | ✅ |
| **Links & screens** | Open deep links (the app's own link schemes are suggested), save the ones you use, and open any screen of the app with an action, data and typed extras. Private (non-exported) screens need the SDK; Android only lets the app itself open those. | ✅ exported screens |
| **Background work** | Lists the app's WorkManager work and JobScheduler jobs: what each needs (network, charging…), what it's still waiting for and when it can run next. **Run now** starts one straight away, ignoring its delay and constraints; **Cancel** stops it. | ✅ cancelling WorkManager work needs the SDK |
| **Feature flags** | Import flags (JSON or Firebase Remote Config) and override them for testing. [More below](#feature-flags). | ✅ |
| **App controls** | Restart, stop or clear the app's data, grant or revoke its runtime permissions, switch the app's language (Android 13+, including pseudo-locales for long text and RTL), turn **TalkBack** on or off to hear what screen-reader users hear, and save or open **bug reports**. | ✅ |

Without the SDK, Peekr inspects any *debuggable* app (anything you run from Android Studio) over adb. It's listed in the sidebar with an **adb** tag. Release builds from the Play Store aren't debuggable, so Peekr can't see them.

**Device toggles** change device-wide settings over adb, so they work with any app, or with no app at all:

| Group | Toggles |
|---|---|
| Appearance | Dark theme, font size (0.85×–2×), bold text (API 31+), display size |
| Connectivity | Airplane mode, Wi-Fi, mobile data |
| Location | Fake GPS position: city presets or your own coordinates, and **Off** to go back to the emulator's default (emulators only) |
| Developer | Animation speed (off–5×), show layout bounds, show taps |
| Deep links | Open any URL or deep link the way tapping a link would |

### Bug reports

**Save bug report…** (in App controls) saves one `.peekr` file with what Peekr has for the selected app: logs, network calls, crashes, preferences, feature flag overrides, the app version, the device and a screenshot, plus a note on what went wrong. Attach it to a ticket. Whoever receives it opens it with **Open report…** and browses it like a live app, read-only, with the note and screenshot above every screen. It works for Android (with or without the SDK) and iOS Simulator apps. Reports can contain personal data from the app, so share them like you'd share logs.

**Reset all** puts every toggle back to Android's default in one go, including the GPS position.

**Capture** (also under Device) takes screenshots and screen recordings, with a preview of the last screenshot and buttons to open it or show it in its folder. Choose a folder for screenshots and one for recordings; Peekr remembers them (the Desktop is the default).

**Side by side** (next to "Apps" in the sidebar) splits the window into two panes, each with its own app and screen, for example Android and iOS logs of the same flow.

Font *family* can't be changed over adb on stock Android, because it's a manufacturer setting. Over wireless adb, turning off Wi-Fi or turning on airplane mode will disconnect Peekr.

## iOS Simulator (macOS)

On a Mac with Xcode, Peekr finds every booted iOS Simulator and lists the apps installed on it, tagged **iOS**. Nothing goes into your app: Simulator apps run on your Mac, so Peekr reads them directly.

| Feature | iOS Simulator |
|---|---|
| Logs | ✅ the app's unified log (`Logger`, `os_log`, `NSLog`; Swift's `print()` doesn't go there) |
| Database | ✅ every SQLite file in the app's data folder (Core Data, SwiftData, GRDB), read **and** write |
| Preferences | ✅ `UserDefaults`, edited live; arrays, dictionaries and dates are shown read-only |
| Crashes | ✅ the crash reports macOS writes for Simulator apps, titled with what happened and where (e.g. "Swift runtime failure in Sample.crash()") |
| App controls | ✅ restart, stop, clear data; grant, revoke or reset privacy permissions; app language; **test push notifications** (alert, badge, silent and deep-link templates) |
| Performance | ✅ memory and CPU (frame timing needs Instruments) |
| Bug reports | ✅ logs, crashes, preferences, device info and a screenshot |
| Background work | ❌ BGTaskScheduler can't be read from outside the app |
| Layout inspector | ✅ through the debugger, like Xcode's View Debugger: UIKit views and the accessibility elements of SwiftUI, sizes in points, plus the accessibility check (44 pt targets). The app pauses for about a second per capture |
| Files | ✅ the app's data folder (Documents, Library, tmp) |
| Links & screens | ✅ deep links, with the app's URL schemes suggested; iOS has no separately launchable screens |
| Screen reader | ❌ VoiceOver isn't available in the Simulator; Peekr points to Accessibility Inspector |
| Network / Mocks | ❌ not yet |

The **Device → Simulator** screen covers dark mode, Dynamic Type text size, increased contrast, a clean status bar (9:41), simulated location (presets or your own coordinates), deep links and **push notifications** with a JSON editor, plus **Reset all**. **Device → Capture** takes screenshots and screen recordings of the Simulator. Physical iPhones aren't supported yet.

There's a sample app in [`ios-sample/`](ios-sample): run `brew install xcodegen && xcodegen generate` there, then open `PeekrSampleIOS.xcodeproj`.

## Feature flags

The **Feature flags** screen lists your app's flags and lets you override any of them for testing: switch booleans on or off, or set a text or number value. Every overridden flag is badged, and **Reset all** puts everything back. Overrides stay on the device until you remove them.

**Getting your flags in:** use **Import JSON / Firebase…**. Imported flags are remembered per app.
- **A Firebase Remote Config template**, exported with `firebase remoteconfig:get -o template.json` (parameter groups, descriptions and value types are kept).
- **Peekr's JSON format**, see [`examples/flags.json`](examples/flags.json):
  ```json
  { "flags": [ { "key": "new_checkout", "type": "boolean", "default": false, "description": "Redesigned checkout", "group": "Checkout" } ] }
  ```
- **A plain map of defaults**: `{ "new_checkout": false, "max_items": 20, "welcome_title": "Hi" }`.

On Android with the SDK, flags also appear **automatically** the first time your code reads them.

**Making the app honour overrides:** wrap your normal lookup (Firebase, LaunchDarkly, your own…) so Peekr's override wins in debug builds.

Android (with the SDK). Overrides apply **live**, without a restart, and release builds always return your value:
```kotlin
val enabled = PeekrFlags.boolean("new_checkout", default = remoteConfig.getBoolean("new_checkout"))
val title = PeekrFlags.string("welcome_title", default = remoteConfig.getString("welcome_title"))
val maxItems = PeekrFlags.number("max_items", default = remoteConfig.getDouble("max_items"))
```

iOS (no library; add this to your app):
```swift
enum PeekrFlags {
    static func bool(_ key: String, default value: Bool) -> Bool { override(key).map { $0 == "true" } ?? value }
    static func string(_ key: String, default value: String) -> String { override(key) ?? value }
    static func number(_ key: String, default value: Double) -> Double { override(key).flatMap(Double.init) ?? value }

    private static func override(_ key: String) -> String? {
        #if DEBUG
        return UserDefaults.standard.string(forKey: "peekr.flag.\(key)")
        #else
        return nil
        #endif
    }
}
// let enabled = PeekrFlags.bool("new_checkout", default: remoteConfig["new_checkout"].boolValue)
```

<details>
<summary>Where overrides are stored</summary>

Overrides are stored as strings in the app's own preferences: the `peekr_flags` SharedPreferences file on Android, and `peekr.flag.<key>` keys in `UserDefaults` on iOS. That's why they also work without the Android SDK, if your app reads that file; Peekr restarts the app so it picks up the change.
</details>

## Adding the SDK to your Android app (optional)

Add the SDK for network inspection, mocks, database writes and live preference edits. It's on **Maven Central**, which every Android project already uses, so there's no repository or token to set up.

**1. Add the dependencies.** Use the [latest release](https://github.com/mostafa-aziz/Peekr/releases/latest) version:

```kotlin
dependencies {
    debugImplementation("io.github.mostafa-aziz:peekr:0.8.0")
    releaseImplementation("io.github.mostafa-aziz:peekr-noop:0.8.0")
}
```

**2. Capture network traffic** by adding the interceptor to your `OkHttpClient`:

```kotlin
OkHttpClient.Builder()
    .addInterceptor(PeekrInterceptor())
    .build()
```

That's it. Peekr starts automatically in debug builds. Run your app, open the desktop app, and it appears within a couple of seconds.

The Kotlin package is `dev.peekr` (`dev.peekr.PeekrInterceptor`, `dev.peekr.PeekrFlags`).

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

Contributions are welcome through pull requests: see [CONTRIBUTING.md](CONTRIBUTING.md).

```
protocol/     Shared message format (Kotlin/JVM + kotlinx.serialization), used by both sides
peekr/        Android SDK: WebSocket server + plugins
peekr-noop/   Release stand-in with the same public API
desktop/      Compose for Desktop app
sample/       Android demo app (OkHttp + Room) with a button per plugin
ios-sample/   iOS demo app (XcodeGen project) used for the Simulator support
examples/     Example feature-flag files (Peekr JSON, Firebase Remote Config)
docs/         README screenshots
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
PEEKR_E2E=1 ./gradlew :desktop:test --tests '*AdbOnlyModeTest*'      # logs, DB, prefs and crashes without the SDK; discovery
PEEKR_E2E=1 ./gradlew :desktop:test --tests '*AppControlsTest*'      # restart, permissions, clear data, capture, deep links, replay
PEEKR_E2E=1 ./gradlew :desktop:test --tests '*FeatureFlagsTest*'     # flag discovery; overrides with the SDK (live) and adb-only
PEEKR_E2E=1 ./gradlew :desktop:test --tests '*LivePreferencesTest*'  # preference edits restyle the running app
PEEKR_E2E=1 ./gradlew :desktop:test --tests '*ConditionsPerformanceTest*' # slow/flaky/offline network, performance, language, GPS
PEEKR_E2E=1 ./gradlew :desktop:test --tests '*BugReportWorkTest*'   # background work (run now, cancel) and bug report files
PEEKR_E2E=1 ./gradlew :desktop:test --tests '*LayoutInspectorTest*' # layout inspector (Views and Compose), TalkBack on/off
PEEKR_E2E=1 ./gradlew :desktop:test --tests '*AccessibilityAuditTest*' # accessibility check on the sample apps
PEEKR_E2E=1 ./gradlew :desktop:test --tests '*AppFilesTest*'        # files: upload, preview, download, delete
PEEKR_E2E=1 ./gradlew :desktop:test --tests '*LinksTest*'           # deep links; exported and private screens with extras
PEEKR_IOS_E2E=1 ./gradlew :desktop:test --tests '*SimulatorModeTest*' # iOS Simulator support (on a Mac; CI runs it)
PEEKR_DOCS_SCREENSHOTS=../docs/screenshots ./gradlew :desktop:test --tests '*DocsScreenshotTest*'  # regenerates the README screenshots
```

**16 KB check:** `scripts/check-16kb.sh <apk>…` fails if an APK contains native libraries or fails `zipalign -P 16`. CI runs it on the sample APKs.

## License

Copyright 2026 Mostafa Salah Aziz. Licensed under the [Apache License, Version 2.0](LICENSE).

The desktop app is packaged and auto-updated with [Conveyor](https://www.hydraulic.dev/) by Hydraulic Software, used under its free license for open-source projects. Thanks, Hydraulic!
