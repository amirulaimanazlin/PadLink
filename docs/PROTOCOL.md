# PadLink protocol

## Step 1 — Discovery (UDP, same Wi-Fi)

| Port  | Direction        | Purpose                                         |
|-------|------------------|-------------------------------------------------|
| 47800 | PC → phone       | Beacons (phone listens here)                    |
| 47801 | phone → PC       | Probes (PC listens here, replies with a beacon) |
| 47802 | phone → PC (TCP) | Pairing and the encrypted control connection    |

All packets are UTF-8 JSON, one object per datagram.

### Beacon (PC → broadcast:47800, every 1 s; or unicast reply to a probe)

```json
{ "app": "padlink", "v": 1, "type": "beacon",
  "id": "3f2a…", "name": "DESKTOP-ABC", "port": 47802 }
```

- `id` — stable random ID per PC (stored in `%APPDATA%\PadLink\device.json`).
- `name` — display name (defaults to the computer name).
- `port` — TCP port of the control channel (used from step 2).

The PC sends to the subnet broadcast address of every active IPv4 interface
**and** to `255.255.255.255`, so it works on PCs with several adapters.

### Probe (phone → broadcast:47801)

```json
{ "app": "padlink", "v": 1, "type": "probe" }
```

Sent when the app opens and every 5 s. The PC answers immediately with a
unicast beacon to `<phone ip>:47800`, so the phone doesn't wait a full beacon
interval.

### Online / offline rule (phone)

- A PC is **online** while a beacon was received in the last **3.5 s**.
- Otherwise it is shown as **offline** (kept in the list with "last seen").
- The phone uses the beacon packet's source IP as the PC's address.

Packets with a different `app` or a newer major `v` are ignored.

## Step 2 — Pairing and secure connection (TCP 47802)

### Framing

Every message is a frame: a 4-byte big-endian length, then that many bytes
(max 64 KiB). Handshake frames are UTF-8 JSON in the clear. After a session is
set up, every frame is AES-256-GCM ciphertext + 16-byte tag (see below).

Binary values in JSON are standard Base64. Crypto: ECDH on P-256 (public keys as
65-byte uncompressed points), SHA-256, HMAC-SHA256, HKDF-SHA256.

### Pairing (once per phone ↔ PC)

Numeric comparison with a commitment, so a device in the middle can't pick its
keys to make the 6-digit codes match.

```
phone → PC  {type:"pair_start", v:1, deviceId, deviceName, commit}   commit = SHA256(phonePub ‖ phoneNonce)
PC → phone  {type:"pair_pc_key", pcId, pcName, pub, nonce}
phone → PC  {type:"pair_phone_key", pub, nonce}                      PC checks commit
```

Both sides then compute

```
shared     = ECDH(own private, other public)                 (raw X coordinate, 32 bytes)
transcript = SHA256("padlink-pair-v1" ‖ phonePub ‖ pcPub ‖ phoneNonce ‖ pcNonce)
code       = big-endian uint32(SHA256("padlink-sas" ‖ transcript)[0..4]) mod 1 000 000, 6 digits
pairKey    = HKDF(ikm=shared, salt=transcript, info="padlink pairing key", 32 bytes)
```

The PC shows `code`; the user types it on the phone; the phone compares it with
its own `code` (3 tries). Then:

```
phone → PC  {type:"pair_confirm", mac}   mac = HMAC(pairKey, "phone-confirm" ‖ transcript)
PC → phone  {type:"pair_ok", mac}        mac = HMAC(pairKey, "pc-confirm" ‖ transcript)
```

Either side may send `{type:"pair_cancel"}` / `{type:"pair_failed", reason}`.
Both store `pairKey` (PC: DPAPI-protected in `%APPDATA%\PadLink\paired.json`;
phone: app-private storage). The PC closes the connection after pairing.

### Session (every connection after pairing)

```
phone → PC  {type:"hello", v:1, deviceId, nonce}                     nonce = 16 random bytes (nP)
PC → phone  {type:"challenge", pcId, nonce, proof}                   nonce = nC, proof = HMAC(pairKey, "pc-auth" ‖ nP ‖ nC)
phone → PC  {type:"auth", proof}                                     proof = HMAC(pairKey, "phone-auth" ‖ nP ‖ nC)
```

If the PC doesn't know the phone it answers `{type:"error", code:"not_paired"}`.

```
okm        = HKDF(ikm=pairKey, salt=nP ‖ nC, info="padlink session v1", 64 bytes)
phone→PC key = okm[0..32],  PC→phone key = okm[32..64]
GCM nonce  = 4 zero bytes ‖ 8-byte big-endian message counter (per direction, from 0)
```

The counter makes replayed or reordered frames fail to decrypt. The first
encrypted message is PC → phone `{type:"ready", pcName}`.

### Heartbeat

The phone sends `{type:"ping", id}` every 2 s; the PC answers `{type:"pong", id}`.
Either side drops the connection after 6 s with nothing received.
`{type:"bye"}` closes cleanly.

## Step 3 — Trackpad (phone → PC, inside the encrypted session)

| Message | Meaning |
|---|---|
| `{type:"move", dx, dy}` | Relative pointer move in PC pixels (ints, clamped to ±4000). |
| `{type:"scroll", dx, dy}` | Wheel units, 120 = one notch. `dy > 0` scrolls up, `dx > 0` scrolls right (clamped to ±2400). |
| `{type:"click", button}` | Press and release. `button` is `left`, `right` or `middle`. |
| `{type:"button", button, down}` | Press (`down:true`) or release (`down:false`) and hold, for drags. |

- The phone turns gestures into these messages (`TrackpadGestures.kt`): slide = move (with
  speed-based acceleration), tap = left click, two-finger tap = right click, two-finger slide =
  natural scroll, tap-then-slide = drag. On-screen Left/Right buttons send `button` press/release.
- Back-to-back `move`s (and `scroll`s) waiting to be sent are merged, so a slow network sends fewer,
  bigger steps rather than lagging. Order relative to clicks and presses is preserved.
- The PC injects with `SendInput` (relative moves, so Windows' pointer speed settings still apply).
  `left` means the primary button, so "swap mouse buttons" is respected. Buttons a phone is holding are
  released if its session ends. Windows doesn't allow input into apps running as administrator
  unless PadLink also runs as administrator.

## Step 4 — Keyboard (phone → PC, inside the encrypted session)

| Message | Meaning |
|---|---|
| `{type:"text", text}` | Type text as-is, any language or emoji (max 2000 chars). `\n` = Enter, `\t` = Tab. |
| `{type:"key", key, mods?}` | One key press with modifiers held. `key` is a name below or a single character; `mods` is any of `ctrl`, `alt`, `shift`, `win`. |

Key names: `backspace delete enter tab escape space up down left right home end pageup pagedown
insert printscreen menu win f1`…`f12`.

- **Phone:** the on-screen keyboard keeps the current word "composing" and keeps replacing it
  (suggestions, autocorrect, swipe and voice typing). `ImeTextTracker.kt` sends each replacement as
  the difference: backspaces for the changed end, then the new characters. A hardware keyboard plugged
  into the phone works too. Ctrl/Alt/Shift/Win on the bar apply to the next key, then switch off.
- **PC:** text is typed with `KEYEVENTF_UNICODE`, so it doesn't depend on the PC's keyboard layout.
  A character `key` with modifiers (Ctrl+C) uses the layout's real key (`VkKeyScan`), adding Shift or
  AltGr when that character needs it. Each message is sent as one `SendInput` batch.
- `--dry-run-input` (development only) logs input to `log.txt` instead of injecting it.

## Step 5 — Media, volume and presentation remote

Phone → PC:

| Message | Meaning |
|---|---|
| `{type:"media", action}` | Media key: `playpause next previous stop volumeup volumedown mute`. |
| `{type:"volume_set", level}` | Set the speakers' volume, 0–100 (unmutes, like Windows' own slider). |

PC → phone (sent when a phone connects, then whenever the value changes; checked every 0.4 s):

| Message | Meaning |
|---|---|
| `{type:"volume", available, level, muted}` | Default speakers' volume. `available:false` if there's no output device. |
| `{type:"now_playing", title, artist, app, playing}` | Windows' current media session (Spotify, browsers, VLC…). Empty title = nothing playing. |

- Media keys are ordinary Windows keys (`VK_MEDIA_*`, `VK_VOLUME_*`), so they work with any player
  that supports them, and Windows shows its volume pop-up.
- Volume is read and set with Core Audio (`IAudioEndpointVolume`); "now playing" comes from
  `GlobalSystemMediaTransportControlsSessionManager` (needs Windows 10 2004+).
- The **Slides** tab uses `key` messages: Start = F5, From here = Shift+F5, Black = B, End = Esc,
  Next/Back = Page Down/Page Up (what presentation clickers send).
- **Phone volume buttons** (handled in `MainActivity.dispatchKeyEvent`): on the Slides tab they
  change slides (held-down repeats ignored); elsewhere, if the setting is on, they send
  `volumeup`/`volumedown`. They're left alone when not connected.
- Back-to-back `volume_set` messages waiting to be sent are merged (only the latest level matters).

## Step 6 — Power controls and the window in front

Phone → PC:

| Message | Meaning |
|---|---|
| `{type:"power", action}` | `lock sleep screenoff signout restart shutdown`. Done at once. |
| `{type:"shutdown_timer", minutes}` | Shut down in 1–1440 minutes (replaces a running timer); 0 cancels. |

PC → phone:

| Message | Meaning |
|---|---|
| `{type:"power_refused", action}` | Power controls are turned off in the tray menu ("Allow power controls from phones"). |
| `{type:"shutdown_timer_status", secondsLeft}` | On connect and on every change; -1: no timer. A PC that never sends it has no timer. |
| `{type:"active_window", title, app, icon}` | The window in front on the PC; `icon` is a 32 px PNG, base64. Sent on connect and when it changes. |

- The phone asks for confirmation before sign out, restart and shut down; the PC shows nothing and
  acts straight away.
- Sign out / restart / shut down use `shutdown.exe` with `/f`: apps are closed without asking, because the phone can't reach Windows'
  "apps are preventing shutdown" screen. Only the shutdown when the phone leaves (`away_action`) goes without `/f`.
- **Shutdown timer** (PC 1.6.6+): the PC keeps the time, also when the phone disconnects. For the last 60 s it shows a countdown with
  Cancel; the tray menu can cancel it too. If the PC was asleep when it ran out, nothing happens. PadLink doesn't update itself while it runs.
- Lock = `LockWorkStation`, sleep = `SetSuspendState`, screen off = `SC_MONITORPOWER`.

## Step 7 — App switcher and browser remote

Phone → PC:

| Message | Meaning |
|---|---|
| `{type:"windows_list"}` | Asks for the open windows (the phone asks every 2 s while the list is on screen). |
| `{type:"window_action", id, action}` | `focus`, `minimize` or `close` the window `id` from the list. |
| `{type:"open_url", url}` | Opens an address in the default browser. **Only `http`/`https`**, ≤ 2000 chars; anything else is refused, so a phone can't start programs. |

PC → phone:

| Message | Meaning |
|---|---|
| `{type:"app_icon", key, icon}` | An app's icon (32 px PNG, base64), sent once per app per connection, before the first list that uses it. |
| `{type:"windows", items:[{id, title, app, icon, active, minimized}]}` | The windows Alt+Tab would show (max 40). `icon` is an `app_icon` key. |

- Windows are listed like Alt+Tab does: visible, unowned, titled, not tool windows, not cloaked
  (suspended Store apps, other virtual desktops). PadLink's own windows are left out.
- `window_action` only acts on a window that passes the same checks, not on any handle sent.
  Close = `WM_CLOSE` (like clicking ×, so apps can still ask to save). Focus restores a minimised
  window and uses a zero-length mouse move so Windows allows bringing it to the front.
- The browser remote's buttons are ordinary `key` messages (Alt+Left, F5, Ctrl+T, Ctrl+W,
  Ctrl+Shift+T, Ctrl+Tab, Ctrl+L, Ctrl+−/0/=, Ctrl+F, F11, Home/End, Page Up/Down). What's typed in
  the address box becomes `https://…`, or a web search if it doesn't look like an address.

## Step 8 — Clipboard sync

Both ways, only on request.

| Message | Direction | Meaning |
|---|---|---|
| `{type:"clip_get"}` | phone → PC | Send me your clipboard. |
| `{type:"clip_part", id, kind, index, count, data, paste}` | both | One piece of a clip. `kind` = `text` or `image` (PNG, base64). |
| `{type:"clip_empty"}` | PC → phone | The PC's clipboard has no text or picture (e.g. it holds files). |
| `{type:"clip_saved", kind}` | PC → phone | The phone's clip is now on the PC's clipboard. |

- Clips are split so every message fits a 64 KiB frame: 8 000 text characters (safe even if every
  one is JSON-escaped as `\uXXXX`) or 40 000 base64 characters per part. Limits: 1 000 000 text
  characters, 20 000 000 base64 characters (~15 MB) per picture. A new `id` replaces an unfinished
  transfer.
- `paste:true` (phone → PC) presses Ctrl+V after setting the clipboard.
- The phone scales pictures larger than 2560 px down before sending. Pictures from the PC are
  saved in the app's cache and put on the phone's clipboard through a `FileProvider` URI.

## Step 10 — Settings

- Phone (remembered on the phone): pointer speed and scroll speed (40–250 % of the defaults),
  natural or classic scrolling (also for the scroll strip), left-handed (scroll strip on the left,
  Left/Right buttons swapped), volume buttons control the PC, drag to seek (on by default: a tap on
  the Media tab's position bar does nothing, only dragging its handle seeks), and the bottom bar
  (order of the pages, and which show; Mouse always does).
- PC (tray menu): **Start with Windows** writes `HKCU\Software\Microsoft\Windows\CurrentVersion\Run\PadLink`
  (this user only, no admin needed); **Allow power controls from phones**.

## Web version (HTTPS 47803)

The PC app also serves a browser client (`pc/PadLink.Pc/Web/wwwroot`, built into the exe) on
**HTTPS port 47803**, opened from a QR code in the tray menu ("Use from a phone's browser…").

- `GET /` and its files: the page. `Cache-Control: no-cache`, so it always matches the PC app's
  version. A strict Content-Security-Policy allows only the page's own files, its WebSocket and
  `https://lrclib.net` (lyrics, looked up by the browser itself, as the app does).
- `GET /ws` (WebSocket): **the same protocol as TCP 47802** (pairing, then hello / challenge / auth
  and the encrypted session), with **one binary WebSocket message per frame** instead of the 4-byte
  length prefix. Upgrades are refused unless `Origin` is the page itself, so other sites open in the
  phone's browser can't reach the PC.
- HTTPS is needed because browsers only offer WebCrypto (and the clipboard) on secure pages. The
  certificate is self-signed (ECDSA P-256, 10 years, named after the PC and its IPs), made once and
  kept in `%APPDATA%\PadLink\web-cert.bin`, encrypted with DPAPI. The browser warns about it once.
  The pairing code still protects against a man in the middle, as in the app.
- The browser keeps its device id (`web-` + 32 hex), the PC's id and the pairing key in
  `localStorage` for that address. It sends `ping` every 2 s and reconnects when the page is shown again.
- It has the app's pages (Mouse, Keys, Media, Discord, Slides, Screen, Apps, Power, Clipboard,
  Settings) and gets the same messages, including `screen_shot`, files from the PC and `ring`.
- Phone as mic / speaker: a second WebSocket session with `channel:"audio"` in its hello, exactly as
  the app's second connection. Sound is played and recorded in an AudioWorklet (`audio-worklet.js`)
  with the app's buffer and gain rules; it works while the page is open on screen.
- Development: `--web-http` also serves it as plain HTTP on 127.0.0.1:47804 only.

## Audio devices and lyrics (main session)

PC → phone `{type:"audio_devices", outputs:[{id, name, default}], inputs:[…]}`: Windows' active
speakers / headphones and microphones, sent on connect and when they change (checked every 2 s).
Phone → PC `{type:"audio_device_set", id}` makes one the default for every role (apps, calls and
system sounds), through the same `IPolicyConfig` interface Windows' Sound settings use. Only ids of
devices that exist are accepted.

`now_playing` also carries `album`, `positionMs` and `durationMs` (-1 if the player doesn't say).
The position is the PC's estimate at sending time; the phone moves it on by the time since it
arrived while `playing`. A new message goes out when the track, play state or position jumps
(a seek), not every tick. The phone fetches lyrics itself from LRCLIB
(`https://lrclib.net/api/get`, then `/api/search`), only when the user opens them.

## Phone as mic and speaker (a second connection)

The phone opens a **second TCP connection** to port 47802 with the usual hello / challenge / auth,
adding `"channel":"audio"` to the hello. It doesn't replace the main session or count as a phone
connecting. After `ready`, both directions use the encrypted frames, where a payload is either
JSON (first byte `{`) or audio (first byte is the kind):

| First byte | Direction | Payload |
|---|---|---|
| `1` | phone → PC | Microphone: 48 kHz mono 16-bit little-endian PCM, 20 ms per frame. |
| `2` | PC → phone | PC sound: 48 kHz stereo 16-bit little-endian PCM, as captured (~10–20 ms per frame). |

JSON on this connection:

- phone → PC `{type:"audio_start", mic, speaker}`: what to turn on (sent again to change it).
- phone → PC `{type:"ping", id}` every 2 s; the PC answers `pong` and `audio_status`. Either side drops it after 6 s of silence.
- PC → phone `{type:"audio_status", mic, micDevice, speaker, speakerDevice, error}`: `mic` is
  `on`, `off`, `no_cable` or `error`; `micDevice` is what to pick as the microphone in apps
  ("CABLE Output (VB-Audio Virtual Cable)"); `micDefault` is true while the PC has made that its
  default microphone (see below); `speaker` is `on`, `off` or `error`.
- phone → PC `{type:"speaker_stats", bufferMs, targetMs, androidMs, trackMs, underruns, androidRanDry, dropped, maxGapMs, rttMs, lowLatency}`
  every 10 s while the speaker is on: where the delay is. The PC only writes it to its log.

- **Mic:** the PC plays the phone's sound into VB-CABLE's "CABLE Input" (WASAPI shared mode), so it
  comes out of "CABLE Output", a microphone any app can pick. Windows can't add a microphone without
  a driver, hence the cable. While the phone mic is on, "CABLE Output" is also made Windows' default
  microphone (for apps and for calls), so Discord and other apps whose input is "Default" use the
  phone by themselves. The previous defaults come back 5 s after the mic is turned off (not on a
  quick reconnect), unless the person picked another mic meanwhile; they're kept in
  `%APPDATA%\PadLink\mic-default.json` so they also come back after PadLink was closed or crashed. If more than 160 ms piles up (Wi-Fi hiccups), it skips ahead. The phone
  raises quiet speech with an automatic gain (up to +20 dB, held during silence, peaks softly limited).
- **Speaker:** WASAPI loopback capture (20 ms buffer) of the output that is playing, converted to
  48 kHz stereo 16-bit. The PC queues up to 25 frames (about half a second) for the phone and drops
  the oldest beyond that. The phone keeps its own buffer, sized to the longest wait between frames
  in the last 15 s plus 30 ms (50–300 ms); waits of 500 ms or more are the PC being silent, not
  Wi-Fi. When more than that was in hand for 4 s straight, it skips the surplus. In front of it, a
  low-latency AudioTrack holds only about 20 ms.
- One audio connection at a time: a new one replaces the old. On the phone a foreground service
  (types microphone / mediaPlayback, with a notification) keeps it going with the screen off.

## Every player (1.4)

Windows' media keys reach only the player it thinks is current, so with two playing (Spotify and a
browser tab, say) the phone couldn't choose. The PC also sends, when anything changes:

PC → phone `{type:"media_players", players:[{id, app, title, artist, album, playing, current,
canPrevious, canNext, canSeek, positionMs, durationMs, art}]}`: every app with a media session (at most 10).
`id` is the app's id, plus `#n` for a second session of the same app; `current` marks the one the
media keys reach. Positions work as in `now_playing`.

Phone → PC:

- `{type:"media_control", player, action}` with `action` one of `playpause`, `play`, `pause`,
  `next`, `previous`, `stop`: sent straight to that player (unknown ids are ignored).
- `{type:"media_seek", player, positionMs}`: jumps within the track, if the player allows it (`canSeek`).

`now_playing` and the `media` keys still work as before, for the web version and older phones. The
phone shows the player the user picked while it's there; otherwise one that's playing (the current
one first), else the current one.

### VB-CABLE set-up (1.4)

`audio_status` also carries `cableSetup` (`""`, `installing`, `done`, `restart` or `failed`) and
`cableError`. Phone → PC `{type:"audio_setup"}` on the audio connection asks the PC to offer
installing VB-CABLE. The PC also offers it, once per run, when a phone turns the mic on without the
cable. The PC asks the person at the PC first (Yes / No). On Yes it downloads VB-Audio's driver pack
over HTTPS from `download.vb-audio.com`, checks with WinVerifyTrust that the installer's Authenticode
signature is valid and is VB-Audio's (Vincent Burel), and runs it elevated with `-i -h`. Windows shows
its permission prompt. The mic starts by itself at the next ping once the cable shows up.

## Album covers (1.5)

Each `media_players` entry has `art`: a key for its cover (a hash of app, title, artist and album;
"" when the player gives none). The PC sends each cover once per connection, before or soon after
the first list that names it:

PC → phone `{type:"media_art", key, image}`: the cover as a JPEG, at most 320 px, base64. The PC keeps
the last 12 covers; the phone keeps the last 12 too and draws the shown player's cover, blurred and
dimmed, behind the Now Playing card.

## Discord (1.5)

Phone → PC `{type:"discord", action, channel?}`:

- `mute`, `deafen`: Discord's own Ctrl+Shift+M / Ctrl+Shift+D.
- `leave`: Ctrl+Shift+F9, which the user assigns once to Discord's "Disconnect From Voice Channel" keybind.
- `join` with `channel` (max 80 characters): Ctrl+K (quick switcher), types `!` + the name, Enter.
- `open`: brings Discord forward, or starts it.

Discord has no public API for this, and its window exposes no accessibility tree, so the PC brings
Discord's window forward, presses the keys, and puts back the window that was in front (hiding or
minimising Discord again). PadLink can't tell whether you're muted. PC → phone `{type:"discord_status", running}`: sent on connect and whenever Discord starts or quits
(checked every 2 s); the phone shows its Discord tab only while `running`. Problems come back as
`{type:"discord_result", ok:false, message}`, shown on the phone. Mic and speakers are the PC's
default devices (`audio_device_set`), which Discord follows while its devices are set to Default.


## Sending files and links (1.6)

Phone → PC, from Android's share menu:

- `share_text {text}`: one http(s) link opens in the PC's browser, any other text goes on its clipboard. Reply: `share_done {action: "opened" | "copied"}`.
- Files: `file_start {id, name, size}`, then `file_part {id, index, data}` (Base64, up to 36 000 bytes each, in order from 0), then `file_end {id}`; `file_cancel {id}` gives up. The PC saves to its Downloads folder and replies `file_saved {id, name}` or `file_failed {id, message}`.

PC → phone (Explorer › Send to › Phone (PadLink), or the tray menu) uses the same `file_*` messages the other way; the phone saves to Downloads/PadLink and replies `file_saved`. A browser offers the file as a download and replies `file_saved` once it has it all.

## Ring my phone (1.6)

PC → phone `ring {}`: the phone rings at alarm volume for up to 30 s, even on silent, until Stop.

## When the phone leaves (1.6)

Phone → PC `away_action {action: "none" | "lock" | "sleep" | "shutdown"}`, sent on every connection. If the connection drops without a `bye`, the PC pings the phone's address every 4 s for 30 s. If the phone answers, it is still on the Wi-Fi and nothing happens; nor if it reconnects, or the PC itself has lost its network. Otherwise the PC locks, or shows a 30 s countdown that can be cancelled and then sleeps or shuts down (locks instead if power controls are off). Drops while the PC itself sleeps or wakes don't count.

## Screen snapshots (1.6)

Phone → PC `screen_peek {monitor}` (−1: the screen with the mouse). The PC replies with `screen_shot {id, part, parts, width, height, monitor, monitors, data}`: a JPEG (at most 1600 px on its long side) in Base64, split into parts of 48 000 characters sent in order. It replies `screen_denied {message}` while "Let phones see the screen" is off in the tray menu, or if the capture fails. The PC shows a notice at most every 5 minutes while a phone looks.

## Slides tab (1.6)

PC → phone `slides_status {open}`, on connect and whenever it changes (checked every 2 s): true while PowerPoint, LibreOffice Impress or WPS Presentation runs, or a window's title shows Google Slides, Canva, PowerPoint for the web, Keynote or Prezi (for a browser, that's the tab in front). The phone shows its Slides tab only while it's true; a PC app that never sends it (older than 1.6) keeps the tab.
