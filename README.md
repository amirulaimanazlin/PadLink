# PadLink

Use your Android phone as a trackpad, keyboard and remote for your Windows PC over the same Wi-Fi.

| Folder     | What                                                  |
|------------|-------------------------------------------------------|
| `pc/`      | Windows tray app (C# / .NET 8, WinForms)              |
| `android/` | Android app (Kotlin, Jetpack Compose)                 |
| `docs/`    | Wire protocol (`PROTOCOL.md`)                         |
| `tools/`   | Dev helpers (`listen-beacons.ps1` = fake phone)       |

## Status

- [x] **Step 1 — Discovery:** PC broadcasts a beacon; phone shows PCs as online/offline live.
- [x] **Step 2 — Pairing + secure connection:** 6-digit code on first connect, then an
      authenticated, AES-GCM-encrypted session with a 2 s heartbeat and auto-reconnect.
- [x] **Step 3 — Trackpad:** while connected, the phone is a trackpad: slide to move, tap to click,
      two-finger tap to right-click, two-finger slide to scroll, tap-then-slide to drag, plus
      Left/Right buttons. Gesture logic has unit tests (`.\gradlew.bat testDebugUnitTest`).
- [x] **Step 4 — Keyboard:** tap "Keyboard" on the trackpad screen. Typing (including suggestions,
      autocorrect, swipe and voice typing) goes to the PC, plus a bar with Ctrl/Alt/Shift/Win, Esc,
      Tab, arrows, Home/End, PgUp/PgDn, Del, Start, PrtSc and F1–F12.
- [x] **Step 5 — Media and slides:** a Media tab shows what's playing on the PC, with
      play/pause/next/previous/stop, a live volume slider, mute, and the phone's volume buttons
      controlling the PC's volume (can be switched off). A Slides tab is a presentation clicker:
      Start, From here, Black, End, big Next/Back, a talk timer, and volume buttons change slides.
- [x] **Step 6 — Power and layout:** a Power tab locks, sleeps, turns off the screen, signs out,
  restarts or shuts down the PC (the last three ask for confirmation on the phone first). The top bar shows the window in front on the PC and what's playing; the trackpad has a
  scroll strip and Left / Middle / Right buttons; Ctrl/Alt/Shift/Win sit above the phone keyboard.
- [ ] Step 7 — App switcher and web/browser remote
- [ ] Step 8 — Clipboard sync (text and images, both ways)
- [ ] Step 9 — Air mouse (move the pointer by tilting the phone)
- [ ] Step 10 — Polish: settings (pointer speed, scroll speed and direction, left-handed), start
      with Windows

## Run the PC app

Requires the .NET 8 SDK.

```powershell
dotnet run --project pc\PadLink.Pc
```

A phone icon appears in the tray (green = visible, blue = phone connected, grey = paused).
Right-click it for the PC's IP, paired phones (with "Forget"), Pause/Resume, and Exit.
The first time a phone connects, a window shows a 6-digit code to type on the phone.

Data lives in `%APPDATA%\PadLink\`: `device.json` (this PC's ID), `paired.json`
(paired phones; keys encrypted with Windows DPAPI) and `log.txt`.

Development only: `PadLink.exe --allow-multiple` lets a new build run next to an old one, and
`--dry-run-input` logs mouse/keyboard input to `log.txt` instead of performing it.

The first run may show a Windows Firewall prompt: allow **Private networks**, or your
phone won't be able to connect.

Check it without a phone:

```powershell
powershell -ExecutionPolicy Bypass -File tools\listen-beacons.ps1
```

## Run the Android app

1. Install [Android Studio](https://developer.android.com/studio) (it brings the JDK and Android SDK).
2. **File → Open** → the `android` folder. Let Gradle sync (first time downloads Gradle 8.10.2 and dependencies).
3. On the phone: enable **Developer options → USB debugging**, plug it in, press **Run**.

If Android Studio asks for a Gradle JVM, pick **JVM 21** (Gradle 8.10.2 doesn't run on Java 25).

Command-line build and install (phone plugged in with USB debugging on):

```powershell
cd android
$env:JAVA_HOME = "$env:USERPROFILE\.jdks\jbr-21.0.13.1"
.\gradlew.bat installDebug
```

Phone and PC must be on the same Wi-Fi network. Some routers have "AP/client isolation"
(common on guest networks) which blocks device-to-device traffic — turn it off if the PC never appears.
