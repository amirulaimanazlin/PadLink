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
      hold still or two-finger tap to right-click, two-finger slide to scroll, tap-then-slide to drag, plus
      Left/Right buttons. Gesture logic has unit tests (`.\gradlew.bat testDebugUnitTest`).
- [x] **Step 4 — Keyboard:** tap "Keyboard" on the trackpad screen. Typing (including suggestions,
      autocorrect, swipe and voice typing) goes to the PC, plus Ctrl/Alt/Shift/Win and tabs of extra keys
      (Keys, Arrows, F1–F12, Shortcuts) with no sideways scrolling: Esc,
      Tab, arrows, Home/End, PgUp/PgDn, Del, Start, PrtSc and F1–F12.
- [x] **Step 5 — Media and slides:** a Media tab shows what's playing on the PC, with
      play/pause/next/previous, ±10 s skip on long videos, a live volume slider, mute, and the phone's volume buttons
      controlling the PC's volume (can be switched off). A Slides tab is a presentation clicker:
      Start, From here, Black, End, big Next/Back, a talk timer, and volume buttons change slides.
- [x] **Step 6 — Power and layout:** a Power tab locks, sleeps, turns off the screen, signs out,
  restarts or shuts down the PC (the last three ask for confirmation on the phone first), or shuts it down after a timer. The top bar shows the window in front on the PC and what's playing; the trackpad has a
  scroll strip and Left / Middle / Right buttons; Ctrl/Alt/Shift/Win sit above the phone keyboard.
- [x] **Step 7 — Apps and browser:** an Apps tab lists the PC's open windows (with their icons) to
      switch to, minimise or close, and a Browser remote opens an address or search in the PC's
      browser, with back/forward/reload, tabs, zoom, find, full screen and page scrolling.
- [x] **Step 8 — Clipboard:** the clipboard button in the top bar copies the phone's clipboard (text
      or a picture) to the PC, or pastes it there straight away, and fetches the PC's clipboard onto
      the phone. Only when you tap: nothing is shared automatically.
- ~~Step 9 — Air mouse~~ (skipped)
- [x] **Step 10 — Settings:** the gear in the top bar sets pointer speed, scroll speed, natural or
      classic scrolling, left-handed layout and the volume buttons. On the PC, the tray menu has
      "Start with Windows" and "Allow power controls from phones".
- [x] **Phone as mic / speaker:** talk in Discord (or any app) through the phone's microphone, and
      hear the PC's sound on the phone, also with the screen off. See [Phone as mic and speaker](#phone-as-mic-and-speaker).
- [x] **Every player:** the Media tab lists everything playing on the PC (Spotify, a browser tab,
      a video player…), each with its own play / pause; tap one to control it with the big buttons.
- [x] **Lyrics and sound devices:** the Media tab shows the lyrics of what the PC is playing (timed
      lines follow the song), and switches the PC's speakers / headphones and microphone.
- [x] **Discord tab (1.5):** mute, deafen, join a voice channel by name, leave the call, switch the
      PC's mic and speakers, and open Discord. Leave needs one Discord keybind (Ctrl+Shift+F9 for
      "Disconnect From Voice Channel").
- [x] **Your bottom bar (1.5):** Settings → Bottom bar reorders the pages and hides the ones you
      don't use. The album cover shows behind the player, and the position bar seeks only when dragged
      (a Settings switch).
- [x] **Companion (1.6):** share links, text and files to PadLink to send them to the PC; send
      files to the phone from Explorer (Send to › Phone (PadLink)) or the tray; ring the phone from the
      tray; and have the PC lock, sleep or shut down when the phone leaves the Wi-Fi (Settings › Companion).
- [x] **Screen tab (1.6):** a still picture of the PC's screen, to zoom into (tray switch on the PC).
      Slides shows only while a presentation is open; double-tap the album cover to skip.
- [x] **Web version:** any phone (iPhone too) can use PadLink from its browser, with no app to
      install. The PC app serves the page itself; see [Use it from a browser](#use-it-from-a-browser).

## Install

1. **Phone:** download `PadLink.apk` from the [latest release](https://github.com/amirulaimanazlin/PadLink/releases/latest)
   on your Android phone and open it. Allow installing from that app when Android asks (and tap
   "Install anyway" if Play Protect warns, since it isn't from the Play Store).
2. **PC:** download `PadLink.exe` from the same release and run it (no install or .NET needed), then
   right-click the mouse icon in the tray and tick **Start with Windows**. Or, from this repo, run
   `powershell -ExecutionPolicy Bypass -File tools\install-pc.ps1` after building it (see below): it installs
   to your user's Programs folder, adds a Start menu shortcut and starts PadLink at every sign-in.
   Allow it on **Private networks** if Windows Firewall asks.
3. Same Wi-Fi on both, open PadLink on the phone, tap your PC and enter the 6-digit code it shows.

### Use it from a browser

No app needed, so it works on iPhones and on phones that can't install the APK.

1. On the PC, right-click PadLink's tray icon → **Use from a phone's browser…**. A QR code appears.
2. Scan it with the phone's camera. It opens `https://<the PC's IP>:47803/`, a page served by the
   PadLink app on your PC over your Wi-Fi. Nothing goes through the internet.
3. The first time, the browser warns that the connection isn't private. That's expected: PadLink
   makes its own certificate, which browsers don't know. Tap **Advanced → Proceed**.
4. Tap **Pair with this PC** and type the code the PC shows. Next time it connects by itself.
5. Optional: the browser's **Add to Home screen** gives the page a PadLink icon.

It has the trackpad, keyboard (with Ctrl/Alt/Shift/Win and the special keys), media with volume,
slides and power, using the same pairing and encryption as the app. It works only on the same
Wi-Fi and while PadLink runs on the PC, and it updates together with the PC app. Browsers can't
search the network, so it knows the PC by its IP: if the PC's IP changes, scan the QR code again
and pair once more. The Android app still has more (apps, browser remote, clipboard, volume buttons).

### Phone as mic and speaker

On the phone: **Media tab → Mic / speaker**. Turn on either or both. A notification shows while it's
on (with a Stop button), and it keeps going with the screen off.

- **Speaker:** the phone plays whatever the PC's default speakers play. Turn the PC's own speakers
  down if you only want it on the phone.
- **Microphone:** Windows can only add a microphone through a driver, so the PC needs the free
  [VB-CABLE](https://vb-audio.com/Cable/) by VB-Audio once. PadLink sets it up for you: turn the mic on
  (or tap **Set up on the PC** on the phone, or use the tray menu's **Set up the phone as a microphone…**)
  and click **Yes** on the PC. PadLink downloads VB-Audio's driver pack from vb-audio.com, checks the
  installer is signed by VB-Audio, and runs it (Windows asks for permission). PadLink can't ship the
  driver itself: VB-Audio's licence doesn't allow it. Then in Discord pick
  **Settings → Voice & Video → Input Device → CABLE Output**.
- Using both at once? Phone headphones avoid friends hearing themselves.

Sound is sent over its own encrypted connection (48 kHz, uncompressed, about 2.3 Mbit/s with both on),
so it never slows down the trackpad.

**Lyrics** (Media tab → Lyrics) come from [LRCLIB](https://lrclib.net), a free, open lyrics
database: the song's title, artist, album and length are sent there, only when you open them.
**PC sound** (Media tab) switches Windows' default speakers / headphones and microphone.

### Virus scan

The PC app was scanned on VirusTotal: **0 of 68** security vendors flagged it
([full report](https://www.virustotal.com/gui/file/dc5ddeb30ad8bcb7d0ac79fe6403f1f4d9d18adf15ab007d3fd5db142ef6b57c), `PadLink.exe` from v1.0.0).

![VirusTotal: 0 of 68 vendors flagged PadLink.exe](docs/brand/virustotal-pc-1.0.0.jpg)

## Run the PC app

Requires the .NET 8 SDK.

```powershell
dotnet run --project pc\PadLink.Pc
```

To build the standalone `dist\pc\PadLink.exe` (what the release has) and install it:

```powershell
dotnet publish pc\PadLink.Pc -c Release -r win-x64 --self-contained true -p:PublishSingleFile=true -p:IncludeNativeLibrariesForSelfExtract=true -p:EnableCompressionInSingleFile=true -o dist\pc
powershell -ExecutionPolicy Bypass -File tools\install-pc.ps1
```

PadLink's mouse icon appears in the tray (purple = visible, green dot = phone connected, grey = paused).
Right-click it for the PC's IP, paired phones (with "Forget"), Pause/Resume, and Exit.
The first time a phone connects, a window shows a 6-digit code to type on the phone.

Data lives in `%APPDATA%\PadLink\`: `device.json` (this PC's ID), `paired.json`
(paired phones; keys encrypted with Windows DPAPI) and `log.txt`.

Development only: `PadLink.exe --allow-multiple` lets a new build run next to an old one, and
`--dry-run-input` logs mouse/keyboard input to `log.txt` instead of performing it, and
`--web-http` also serves the web version as plain HTTP on `http://127.0.0.1:47804/` (this PC only),
which browsers treat as secure, so it can be tried without the certificate warning.

The web version's page is in `pc\PadLink.Pc\Web\wwwroot` and is built into the exe. Its
certificate is kept in `%APPDATA%\PadLink\web-cert.bin` (encrypted with DPAPI).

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
