# Installing Peekr

Peekr is a desktop app for inspecting Android apps while you develop them: logs, network calls (with mocking), databases, preferences and crashes, plus device toggles like dark mode and font size.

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

**Quickest: the sample app.** You need [Git](https://git-scm.com/) and a JDK; Android Studio includes one.

```bash
git clone https://github.com/mostafa-aziz/Peekr.git
cd Peekr
./gradlew :sample:installDebug      # on Windows: .\gradlew :sample:installDebug
```

1. Start an emulator, or plug in a phone with **USB debugging** turned on.
2. Open **Peekr Sample** on the device.
3. It shows up in Peekr within a couple of seconds.

Tap the sample's buttons to see each screen light up.

**Your own app:** add the SDK as described in the [README](README.md#adding-peekr-to-your-app). It's two dependency lines plus `PeekrInterceptor()` on your `OkHttpClient`. The **Device toggles** screen works with any app, no SDK needed.

---

## Troubleshooting

| Problem | Fix |
|---|---|
| Peekr says **"No devices connected"** | Check that `adb devices` lists your device. On a phone, accept the "Allow USB debugging?" prompt. |
| Peekr says **"adb not found"** | Install Platform-Tools and put them on your `PATH` (see [above](#youll-also-need-adb)). |
| The device is listed but **no app appears** | The app must be a **debug** build that includes the Peekr SDK, and it must be open. Peekr retries every 2 seconds. |
| Windows: **"publisher certificate could not be verified"** | Run the PowerShell command again and click **Yes** on the admin prompt; that step installs the certificate. |
| macOS: **"Peekr is damaged and can't be opened"** | That's Gatekeeper reacting to an unsigned download. Use the Terminal command, or run `xattr -dr com.apple.quarantine /Applications/Peekr.app`. |
| You installed an old **0.1.x** `.msi` | Uninstall it first (Settings → Apps). Newer versions use a different, self-updating format. |

Found a bug or have an idea? [Open an issue](https://github.com/mostafa-aziz/Peekr/issues).

---

<sub>Packaged and auto-updated with [Conveyor](https://www.hydraulic.dev/) by Hydraulic, free for open-source projects.</sub>
