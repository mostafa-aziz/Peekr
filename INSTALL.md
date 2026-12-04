# Installing Peekr

Peekr is a desktop app for inspecting Android and iOS apps while you develop them: logs, network calls (with mocking), databases, preferences and crashes, plus device toggles like dark mode and font size.

**Download page:** https://mostafa-aziz.github.io/Peekr/download.html

Once installed, Peekr **updates itself**: every time you open it, it checks for a new version and installs it before starting. You only install once.

> **Why the extra step?** Peekr is a free, open-source hobby project, so it isn't signed with a paid Apple or Microsoft certificate. Windows and macOS are cautious about apps like that, so the first install needs one small extra step, described below. Updates after that are automatic.

---

## You'll also need: adb

Peekr talks to your phone or emulator through **adb**, the Android Debug Bridge.

- **If you have Android Studio,** you already have it, and Peekr finds it automatically.
- **If you don't,** install the [Android SDK Platform-Tools](https://developer.android.com/tools/releases/platform-tools) and either add the folder to your `PATH` or set `ANDROID_HOME` to the folder that contains `platform-tools`.

---

## Windows

**Requires** Windows 10 or 11, 64-bit.

1. Open **PowerShell**: press Start, type `powershell`, press Enter.
2. Paste this command and press Enter:

   ```powershell
   irm https://github.com/mostafa-aziz/Peekr/releases/latest/download/install.ps1 | iex
   ```

3. Windows asks **"Do you want to allow this app to make changes to your device?"** Click **Yes**. This happens once: it tells Windows to trust Peekr's certificate.
4. When the progress bar finishes, open **Peekr** from the Start menu.

<details>
<summary>No admin rights?</summary>

Download `peekr-…-windows-amd64.zip` from the [latest release](https://github.com/mostafa-aziz/Peekr/releases/latest), unzip it anywhere and run `Peekr.exe`. This version **doesn't update itself**, so download a new zip when you want a newer Peekr.
</details>

**Uninstall:** Settings → Apps → Installed apps → Peekr → Uninstall.

---

## macOS

**Works on** both Apple Silicon (M1–M4) and Intel Macs.

1. Open **Terminal**: press ⌘ Space, type `terminal`, press Enter.
2. Paste this command and press Enter:

   ```bash
   curl -L https://github.com/mostafa-aziz/Peekr/releases/latest/download/launch.mac | bash
   ```

3. Peekr downloads the right version for your Mac, puts itself in **Applications**, and opens. From then on, open it from Applications, Launchpad or Spotlight like any other app.

**Install somewhere other than Applications:** use this command instead. It asks where to install; press Enter for Applications, or type a folder such as `~/Tools`. Peekr updates itself wherever it's installed, as long as you can write to that folder.

```bash
curl -fsSL https://raw.githubusercontent.com/mostafa-aziz/Peekr/main/scripts/install-mac.sh | bash
```

To skip the question (for example in a setup script), name the folder: `… | bash -s -- ~/Tools`.

<details>
<summary>Prefer not to use Terminal?</summary>

1. Download `peekr-…-mac-aarch64.zip` (Apple Silicon) or `peekr-…-mac-amd64.zip` (Intel) from the [latest release](https://github.com/mostafa-aziz/Peekr/releases/latest).
2. Unzip it and drag **Peekr** into **Applications**.
3. Open it. macOS will say it can't verify the developer. Click **Done**.
4. Go to **System Settings → Privacy & Security**, scroll down, and click **Open Anyway** next to the Peekr message. Confirm with your password.

You only need to do this once.
</details>

**Uninstall:** drag **Peekr** from Applications to the Trash.

---

## Linux

Download the `.deb` (Debian/Ubuntu) or the `.tar.gz` from the [latest release](https://github.com/mostafa-aziz/Peekr/releases/latest). The `.deb` sets up an apt repository, so Peekr updates with your normal system updates.

---

## Trying it out

**With an iOS app (Mac only):** boot a Simulator from Xcode and run your app on it. Peekr lists it with an **iOS** tag. Try **Device → Simulator** for dark mode, text size and push notifications.

**With your own Android app (no setup):** run a debug build from Android Studio on an emulator or phone, and open Peekr. Your app appears in the sidebar with an **adb** tag within a few seconds. You get logs, crashes, databases, preferences and device toggles straight away, with no code changes.

**For network inspection and mocks:** add the Peekr SDK to your app. It's two dependency lines and `PeekrInterceptor()` on your `OkHttpClient`; see the [README](README.md#adding-the-sdk-to-your-android-app-optional).

**With the sample app:** it has a button for every feature. You need [Git](https://git-scm.com/) and a JDK; Android Studio includes one.

```bash
git clone https://github.com/mostafa-aziz/Peekr.git
cd Peekr
./gradlew :sample:installDebug      # on Windows: .\gradlew :sample:installDebug
```

---

## Troubleshooting

| Problem | Fix |
|---|---|
| Peekr says **"No devices connected"** | Check that `adb devices` lists your device. On a phone, accept the "Allow USB debugging?" prompt. |
| Peekr says **"adb not found"** | Install Platform-Tools and put them on your `PATH` (see [above](#youll-also-need-adb)). |
| The device is listed but **no app appears** | The app must be a **debug** build (Play Store builds aren't debuggable), and it must be running. Peekr checks every 2 seconds. |
| **Network** or **Mocks** says it needs the SDK | Those need code inside the app. Add the SDK as described in the [README](README.md#adding-the-sdk-to-your-android-app-optional). |
| Windows: **"publisher certificate could not be verified"** | Run the PowerShell command again and click **Yes** on the admin prompt; that step installs the certificate. |
| macOS: **"Peekr is damaged and can't be opened"** | That's Gatekeeper reacting to an unsigned download. Use the Terminal command, or run `xattr -dr com.apple.quarantine /Applications/Peekr.app`. |
| You installed an old **0.1.x** `.msi` | Uninstall it first (Settings → Apps). Newer versions use a different, self-updating format. |

Found a bug or have an idea? [Open an issue](https://github.com/mostafa-aziz/Peekr/issues).

---

<sub>Packaged and auto-updated with [Conveyor](https://www.hydraulic.dev/) by Hydraulic, free for open-source projects.</sub>
