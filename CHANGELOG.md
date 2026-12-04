# Changelog

What changed in each Peekr release. The desktop app and the libraries (`peekr`, `peekr-noop`,
`peekr-protocol`) share one version number. Each release's notes on GitHub come from this file.

## [Unreleased]

### Added
- **Accessibility check** in the Layout inspector: tappable elements without a label, touch targets
  under 48 dp (44 pt on iOS) and text with too little contrast, each with how to fix it.
- **Layout inspector for iOS Simulator apps**, through the debugger like Xcode's View Debugger:
  UIKit views and SwiftUI's accessibility elements, with sizes in points.
- **Files**: browse an app's private data folder, preview text and images, and open, download,
  upload or delete files. Android and iOS Simulator.
- **Links & screens**: open deep links (the app's own schemes are suggested) and save them; on
  Android, open any screen of the app with an action, data and typed extras. Private screens open
  through the SDK.
- **Mac: install anywhere.** A new install command asks which folder to install Peekr in instead of
  always using Applications; Peekr keeps updating itself there.

### Changed
- Bug reports are saved and opened from App controls; the sidebar footer only has Check for updates.
- Slightly smaller text in the sidebar menu.

## [0.8.0] - 2026-12-02

### Added
- **Layout inspector** (Android): the screen's element tree next to a screenshot. Click an element in
  the tree or on the screenshot to see its size and position in px and dp, id, text, content
  description and state; search by text, id or class, or outline every element. Works for Views and
  Compose without the SDK, and points out clickable elements a screen reader can't announce.
- **TalkBack** on/off in App controls, to hear what screen-reader users hear. Other accessibility
  services stay as they are. (iOS: VoiceOver isn't available in the Simulator; App controls points to
  Accessibility Inspector instead.)

### Changed
- **Clearer push notification errors** (iOS Simulator). The payload is checked as you type, with the
  line and column of a JSON mistake ("Line 4, column 5: A comma is missing between two values."),
  plus warnings for a missing `"aps"` dictionary or a payload over Apple's 4 KB limit. A failed send
  says what went wrong and what to do ("The Simulator isn't running. Boot it from Xcode or the
  Simulator app, then send again.") right under the Send button, with simctl's full output behind
  **Show details**.
- Other Simulator errors (language, location, permissions…) show simctl's actual reason instead of
  its generic "An error was encountered processing the command" line.
- SDK: built with Kotlin 2.4 and newer libraries, and still usable from apps on Kotlin 2.2 or newer.

### Fixed
- SDK and desktop: system tools (logcat, Explorer, open) are run by their full path.
- iOS Simulators are found even when Apple's Simulator service is slow to start (e.g. right after login).

## [0.7.1] - 2026-12-02

### Added
- **Capture** is its own tab under Device: take a screenshot (with a preview) or a screen recording
  (with a timer), then open it or show it in its folder.
- Choose a folder for screenshots and one for recordings. Peekr remembers them; the Desktop is the default.
- **Reset all** on Device toggles puts every toggle back to its default, on Android and on the iOS Simulator.
- **Off** for the simulated location. On an emulator it moves the GPS back to the emulator's default
  position; tapping the selected city again also turns it off.

### Changed
- Screenshot and Record screen moved from Device toggles to the Capture tab.
- A recording keeps going when you switch to another screen.
- The sidebar menu is more compact, and the app list scrolls on its own when you have many apps.

## [0.7.0] - 2026-12-02

### Added
- **Bug reports**: save one `.peekr` file with the app's logs, network calls, crashes, preferences,
  feature flag overrides, app version, device and a screenshot, plus a note on what went wrong.
  **Open…** shows a report read-only, like a live app. Works for Android (with or without the SDK)
  and iOS Simulator apps.
- **Background work** (Android): the app's WorkManager work and JobScheduler jobs, with what each one
  needs, what it's still waiting for and when it can run. **Run now** starts one straight away;
  **Cancel** stops it (WorkManager work needs the SDK for that).
- SDK: cancelling WorkManager work from the desktop.

### Fixed
- The app list in the sidebar could shrink to a single, cut-off row.

## [0.6.0] - 2026-12-01

### Added
- **Network conditions** (Mocks screen): make requests slow, flaky or offline, for every URL or only
  matching ones. Needs the 0.6.0 SDK.
- **Performance**: live charts of memory, CPU and janky frames (iOS Simulator: memory and CPU).
- **App language** (App controls): switch one app's language, including pseudo-locales for long text
  and right-to-left layouts (Android 13+ and iOS Simulator).
- **Fake GPS location** on Android emulators: city presets or your own coordinates.
- **Test push notifications** for iOS Simulator apps, with alert, badge, silent and deep-link templates.
- **Side by side**: two panes, each with its own app and screen.

### Fixed
- The Logs toolbar fits in narrow panes.

## [0.5.0] - 2026-12-01

### Added
- **Feature flags**: import flags (JSON or Firebase Remote Config) and override them per app, on
  Android and iOS.
- **App controls**: restart, stop or clear an app's data, and grant or revoke its permissions.
- Screenshots, screen recordings and deep links from the device screen.
- Network: **Replay** a request, **Copy as cURL**, and search inside request and response bodies.
- iOS crash reports are titled with what happened and where.

### Fixed
- Peekr no longer hangs on a stuck adb or simctl command.
- Preference edits restyle the sample apps live; iOS apps are found again after a reinstall.

## [0.4.0] - 2026-12-01

### Added
- **iOS Simulator support** (macOS, no SDK needed): logs, databases, preferences, crashes and
  Simulator toggles.

## [0.3.1] - 2026-12-01

### Added
- **Check for updates** button.

## [0.3.0] - 2026-12-01

### Added
- **adb-only mode**: inspect any debuggable Android app without adding the SDK (logs, databases,
  preferences, crashes, device toggles).
- The SDK is on Maven Central as `io.github.mostafa-aziz:peekr`.

## [0.2.2] - 2026-12-01

### Added
- The app version is shown in the sidebar.
- Install guide for Windows, macOS and Linux.

## [0.2.1] - 2026-12-01

### Fixed
- Packaging of the desktop app.

## [0.2.0] - 2026-12-01

### Added
- Installers that update themselves (Windows, macOS, Linux).
- Open source under the Apache 2.0 license.

## [0.1.1] - 2026-12-01

### Fixed
- Windows installer: Start menu and desktop shortcuts, and upgrades replace the old version.

## [0.1.0] - 2026-12-01

First release: the Android SDK, the desktop app and a sample app.
- Logs, network inspection, databases, preferences and crashes.
- Network mocks: serve canned responses instead of calling the server.
- Device toggles: dark mode, font size, airplane mode and more.
