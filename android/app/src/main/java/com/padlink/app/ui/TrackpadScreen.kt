package com.padlink.app.ui

import android.graphics.BitmapFactory
import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import android.widget.Toast
import com.padlink.app.input.PhoneClipboard
import com.padlink.app.net.Clip
import com.padlink.app.net.ClipEvent
import com.padlink.app.net.ClipKind
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.padlink.app.MainViewModel
import com.padlink.app.TrackpadSettings
import com.padlink.app.input.TrackpadGestures
import com.padlink.app.net.ActiveWindow
import com.padlink.app.net.ConnectionState
import com.padlink.app.net.InputEvent
import com.padlink.app.net.MouseButton
import com.padlink.app.net.PcStatus
import kotlin.math.roundToInt

private enum class MediaSheet { Lyrics, Devices, MicSpeaker }

private enum class Tab(val label: String, val icon: ImageVector) {
    Trackpad("Mouse", PadIcons.Mouse),
    Media("Media", PadIcons.MusicNote),
    Discord("Discord", PadIcons.DiscordLogo),
    Slides("Slides", PadIcons.Slideshow),
    Apps("Apps", PadIcons.Apps),
    Power("Power", PadIcons.Power),
    Screen("Screen", PadIcons.Monitor),
}

/**
 * Shown while connected. Layout: a top bar with the PC and the window in front on it (plus what's
 * playing), the current tab's content, and the tab bar.
 */
@Composable
fun ConnectedScreen(state: ConnectionState.Connected, vm: MainViewModel) {
    val view = LocalView.current
    // Keep the screen on while the phone is being used as a remote.
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }

    // Kept in the view model so a brief reconnect doesn't jump back to the first tab.
    var tab by remember { mutableStateOf(Tab.entries.getOrElse(vm.selectedTab) { Tab.Trackpad }) }
    LaunchedEffect(tab) { vm.selectedTab = tab.ordinal }
    var keyboardOpen by rememberSaveable { mutableStateOf(false) }
    val status by vm.connection.status.collectAsStateWithLifecycle()
    val volumeKeys by vm.volumeKeysControlPc.collectAsStateWithLifecycle()
    val trackpad by vm.trackpad.collectAsStateWithLifecycle()
    val update by vm.updater.state.collectAsStateWithLifecycle()
    val tabs by vm.tabs.collectAsStateWithLifecycle()
    val discordChannels by vm.discordChannels.collectAsStateWithLifecycle()
    val companion by vm.companion.collectAsStateWithLifecycle()
    val transfers by vm.transfers.items.collectAsStateWithLifecycle()
    val screen by vm.screen.state.collectAsStateWithLifecycle()
    // A page that was just hidden in Settings: go back to the trackpad.
    // The Discord tab only while Discord is open on the PC, Slides only while a presentation is.
    val pages = tabs.shown.filter {
        (it != NavItem.Discord || status.discordRunning) && (it != NavItem.Slides || status.slidesOpen != false)
    }
    LaunchedEffect(pages, tab) { if (tab.nav !in pages) tab = Tab.Trackpad }

    // Clipboard: content from the PC goes straight onto the phone's clipboard.
    val context = LocalContext.current
    var clipboardOpen by remember { mutableStateOf(false) }
    var settingsOpen by remember { mutableStateOf(false) }
    var mediaSheet by remember { mutableStateOf<MediaSheet?>(null) }
    // The player the Media tab controls, once the user has picked one (see pickPlayer).
    var chosenPlayer by rememberSaveable { mutableStateOf<String?>(null) }
    val audio by com.padlink.app.audio.AudioLink.state.collectAsStateWithLifecycle()
    var lastFromPc by remember { mutableStateOf<Clip?>(null) }
    var clipMessage by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        vm.connection.clipEvents.collect { e ->
            clipMessage = when (e) {
                is ClipEvent.Received -> {
                    runCatching { PhoneClipboard.write(context, e.clip) }
                    lastFromPc = e.clip
                    if (e.clip is Clip.Image) "Picture copied from the PC." else "Text copied from the PC."
                }
                ClipEvent.PcClipboardEmpty -> "The PC's clipboard is empty (or holds files, which aren't sent)."
                is ClipEvent.SavedOnPc -> if (e.kind == ClipKind.Image) "Picture is on the PC's clipboard." else "Text is on the PC's clipboard."
            }
            if (!clipboardOpen) Toast.makeText(context, clipMessage, Toast.LENGTH_SHORT).show()
        }
    }

    DisposableEffect(tab) {
        vm.slidesVisible = tab == Tab.Slides
        onDispose { vm.slidesVisible = false }
    }
    // Back from another tab returns to the trackpad.
    BackHandler(enabled = tab != Tab.Trackpad) { tab = Tab.Trackpad }

    val send by rememberUpdatedState { e: InputEvent ->
        when (e) {
            is InputEvent.Click, is InputEvent.Media, is InputEvent.MediaControl -> view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            is InputEvent.Button -> if (e.down) view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            else -> Unit
        }
        vm.connection.send(e)
    }

    Surface(Modifier.fillMaxSize()) {
        // The PC bar sits just above the tabs; while the phone keyboard is open (and the tabs are
        // hidden) it moves to the top, with a Hide button for the keyboard.
        val pcBar = @Composable { atTop: Boolean ->
            TopBar(
                pcName = state.pc.name,
                latencyMs = state.latencyMs,
                status = status,
                onBack = vm::disconnect,
                onNowPlaying = { tab = Tab.Media },
                barPlayer = status.players?.let { com.padlink.app.net.pickPlayer(it, chosenPlayer) },
                onPlayPause = { player ->
                    send(if (player != null) InputEvent.MediaControl(player.id, com.padlink.app.net.MediaAction.PlayPause) else InputEvent.Media(com.padlink.app.net.MediaAction.PlayPause))
                },
                keyboardOpen = if (keyboardOpen) true else null,
                onKeyboard = { keyboardOpen = it },
                onClipboard = { clipMessage = null; clipboardOpen = true },
                onSettings = { settingsOpen = true },
                modifier = if (atTop) Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                else Modifier.padding(start = 12.dp, end = 12.dp, bottom = 6.dp),
            )
        }
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            if (keyboardOpen) {
                // While typing: just the PC bar on top (its keyboard button or Back closes the keyboard).
                pcBar(true)
            } else {
                UpdateBanner(update, vm::installUpdate, vm.updater::dismiss, Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp))
                Spacer(Modifier.height(8.dp))
            }

            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                TransfersStrip(transfers, onOpen = vm.transfers::open, onDismiss = { vm.transfers.dismiss(it.id) })
                when (tab) {
                    Tab.Trackpad -> TrackpadPanel(trackpad, keyboardOpen, { keyboardOpen = it }, { send(it) })
                    Tab.Media -> MediaPanel(
                        status, chosenPlayer, { chosenPlayer = it }, volumeKeys, vm::setVolumeKeysControlPc,
                        audioOn = audio.active,
                        onLyrics = { mediaSheet = MediaSheet.Lyrics },
                        onDevices = { mediaSheet = MediaSheet.Devices },
                        dragToSeek = trackpad.dragToSeek,
                        onMicSpeaker = { mediaSheet = MediaSheet.MicSpeaker },
                        send = { send(it) },
                    )
                    Tab.Discord -> DiscordPanel(
                        status, micOn = audio.active,
                        recentChannels = discordChannels,
                        onJoined = vm::rememberDiscordChannel,
                        onForget = vm::forgetDiscordChannel,
                        onDevices = { mediaSheet = MediaSheet.Devices },
                        onMicSpeaker = { mediaSheet = MediaSheet.MicSpeaker },
                        onDismissNotice = vm.connection::dismissNotice,
                        send = { send(it) },
                    )
                    Tab.Slides -> SlidesPanel { send(it) }
                    Tab.Apps -> AppsPanel(status) { send(it) }
                    Tab.Power -> PowerPanel(state.pc.name, status, { send(it) }, vm.connection::dismissNotice)
                    Tab.Screen -> ScreenPanel(screen, vm::peekScreen)
                }
                Spacer(Modifier.height(12.dp))
            }

            when (mediaSheet) {
                MediaSheet.Lyrics -> {
                    val player = status.players?.let { com.padlink.app.net.pickPlayer(it, chosenPlayer) }
                    LyricsSheet(
                        player?.info ?: status.nowPlaying,
                        // Tap a line to jump there, when the player can seek.
                        onSeek = player?.takeIf { it.canSeek }?.let { p -> { ms: Long -> send(InputEvent.MediaSeek(p.id, ms)) } },
                    ) { mediaSheet = null }
                }
                MediaSheet.Devices -> DevicesSheet(status.audioDevices, { send(it) }) { mediaSheet = null }
                MediaSheet.MicSpeaker -> MicSpeakerSheet(audio, { mic, speaker -> vm.setAudio(state.pc, mic, speaker) }) { mediaSheet = null }
                null -> Unit
            }
            if (settingsOpen) {
                SettingsSheet(
                    trackpad, vm::setTrackpad, volumeKeys, vm::setVolumeKeysControlPc,
                    tabs = tabs, onTabs = vm::setTabs,
                    companion = companion, onCompanion = vm::setCompanion,
                    updates = { UpdateSection(vm.updater.currentVersion, update, vm::checkForUpdates, vm::installUpdate) },
                    onDismiss = { settingsOpen = false },
                )
            }
            if (clipboardOpen) {
                ClipboardSheet(lastFromPc, clipMessage, { clipMessage = it }, { send(it) }, onDismiss = { clipboardOpen = false })
            }

            if (!keyboardOpen) {
                pcBar(false)
                NavigationBar {
                    pages.forEach { item ->
                        val t = Tab.entries.firstOrNull { it.nav == item }
                        NavigationBarItem(
                            selected = t != null && tab == t,
                            // Keys isn't a page: it opens the phone keyboard over the trackpad.
                            onClick = { if (t != null) tab = t else { tab = Tab.Trackpad; keyboardOpen = true } },
                            icon = { Icon(item.icon, contentDescription = null) },
                            label = { Text(item.label, maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelSmall) },
                        )
                    }
                }
            }
        }
    }
}

private val Tab.nav: NavItem
    get() = when (this) {
        Tab.Trackpad -> NavItem.Mouse
        Tab.Media -> NavItem.Media
        Tab.Discord -> NavItem.Discord
        Tab.Slides -> NavItem.Slides
        Tab.Apps -> NavItem.Apps
        Tab.Power -> NavItem.Power
        Tab.Screen -> NavItem.Screen
    }

/** Icons of the pages, in one slim row, for while the keyboard hides the bottom bar. */
@Composable
private fun PageStrip(items: List<NavItem>, current: NavItem, onPick: (NavItem) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        items.forEach { item ->
            IconToggleButton(checked = item == current, onCheckedChange = { onPick(item) }) {
                Icon(item.icon, item.label)
            }
        }
    }
}

/**
 * ‹  [PC] SNOWBOT2 · [app icon] Window title        [keyboard]
 *    ❚❚ Song - Artist        (or "Encrypted · 3 ms" when nothing is playing)
 */
@Composable
private fun TopBar(
    pcName: String,
    latencyMs: Long?,
    status: PcStatus,
    onBack: () -> Unit,
    onNowPlaying: () -> Unit,
    barPlayer: com.padlink.app.net.MediaPlayer?,
    onPlayPause: (com.padlink.app.net.MediaPlayer?) -> Unit,
    keyboardOpen: Boolean?,
    onKeyboard: (Boolean) -> Unit,
    onClipboard: () -> Unit,
    onSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = colors.surfaceVariant,
    ) {
        Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(PadIcons.ChevronLeft, "Disconnect") }
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(PadIcons.Monitor, null, Modifier.size(18.dp), tint = colors.onSurfaceVariant)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        pcName,
                        Modifier.widthIn(max = 120.dp),
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    status.activeWindow?.let { WindowLabel(it, (barPlayer?.info ?: status.nowPlaying)?.title) }
                }
                // What's playing (the Media tab's player): tap to open Media; the button really plays / pauses.
                val np = barPlayer?.info ?: status.nowPlaying
                if (np != null) {
                    val art = barPlayer?.art?.let { status.art[it] }
                    val cover = remember(art) { art?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }.getOrNull() } }
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClick = onNowPlaying).padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (cover != null) {
                            Image(cover, null, Modifier.size(20.dp).clip(RoundedCornerShape(4.dp)), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
                        } else {
                            Icon(PadIcons.MusicNote, null, Modifier.size(18.dp), tint = colors.onSurfaceVariant)
                        }
                        Spacer(Modifier.width(6.dp))
                        Text(
                            listOf(np.title, np.artist).filter { it.isNotBlank() }.joinToString(" · "),
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Surface(
                            onClick = { onPlayPause(barPlayer) },
                            shape = androidx.compose.foundation.shape.CircleShape,
                            color = colors.primary.copy(alpha = 0.18f),
                            modifier = Modifier.padding(start = 6.dp).size(28.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(if (np.playing) PadIcons.Pause else PadIcons.Play, if (np.playing) "Pause" else "Play", Modifier.size(18.dp), tint = colors.primary)
                            }
                        }
                    }
                } else {
                    Text(
                        "Encrypted" + (latencyMs?.let { " · $it ms" } ?: ""),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
            IconButton(onClick = onClipboard) { Icon(PadIcons.Clipboard, "Clipboard") }
            IconButton(onClick = onSettings) { Icon(PadIcons.Settings, "Settings") }
            if (keyboardOpen != null) {
                IconToggleButton(checked = keyboardOpen, onCheckedChange = onKeyboard) {
                    Icon(PadIcons.Keyboard, if (keyboardOpen) "Hide keyboard" else "Show keyboard")
                }
            } else {
                Spacer(Modifier.width(12.dp))
            }
        }
    }
}

@Composable
private fun WindowLabel(window: ActiveWindow, playingTitle: String? = null) {
    Text(" · ", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    val icon = remember(window.iconPng) {
        window.iconPng?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }.getOrNull() }
    }
    if (icon != null) {
        Image(icon, null, Modifier.size(18.dp))
        Spacer(Modifier.width(4.dp))
    }
    // The window playing what the line below shows: its icon is enough, not the same title twice.
    if (icon != null && !playingTitle.isNullOrBlank() && window.title.contains(playingTitle.take(24), ignoreCase = true)) return
    Text(
        window.title,
        style = MaterialTheme.typography.titleSmall,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** Full-height trackpad with a scroll strip on the right, and Left / Middle / Right buttons. */
@Composable
private fun ColumnScope.TrackpadPanel(
    settings: TrackpadSettings,
    keyboardOpen: Boolean,
    setKeyboardOpen: (Boolean) -> Unit,
    send: (InputEvent) -> Unit,
) {
    // Leaving the tab closes the keyboard.
    DisposableEffect(Unit) { onDispose { setKeyboardOpen(false) } }

    // Left-handed: the scroll strip and the buttons swap sides.
    Row(Modifier.weight(1f).fillMaxWidth()) {
        if (settings.leftHanded) {
            ScrollStrip(settings, onEvent = send, modifier = Modifier.width(48.dp).fillMaxHeight())
            Spacer(Modifier.width(8.dp))
        }
        TouchPad(settings, onEvent = send, modifier = Modifier.weight(1f).fillMaxHeight(), hint = !keyboardOpen)
        if (!settings.leftHanded) {
            Spacer(Modifier.width(8.dp))
            ScrollStrip(settings, onEvent = send, modifier = Modifier.width(48.dp).fillMaxHeight())
        }
    }

    // While typing the trackpad is a slim strip: tap it to click; the buttons come back with the keyboard closed.
    if (!keyboardOpen) {
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth().height(34.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val (first, last) = if (settings.leftHanded) MouseButton.Right to MouseButton.Left else MouseButton.Left to MouseButton.Right
            MouseButtonPad("", first, send, Modifier.weight(3f), description = first.name)
            MouseButtonPad("", MouseButton.Middle, send, Modifier.weight(1f), description = "Middle")
            MouseButtonPad("", last, send, Modifier.weight(3f), description = last.name)
        }
    }
    // Last, so its Ctrl/Alt/Shift/Win bar sits right on top of the phone keyboard.
    KeyboardInput(open = keyboardOpen, onClosed = { setKeyboardOpen(false) }, onEvent = send)
}

@Composable
private fun TouchPad(settings: TrackpadSettings, onEvent: (InputEvent) -> Unit, modifier: Modifier = Modifier, hint: Boolean = true) {
    val currentOnEvent by rememberUpdatedState(onEvent)
    val gestures = remember(settings) {
        TrackpadGestures(
            emit = { currentOnEvent(it) },
            sensitivity = TrackpadGestures.DEFAULT_SENSITIVITY * settings.pointerSpeed,
            scrollSpeed = settings.scrollSpeed,
            naturalScroll = settings.naturalScroll,
        )
    }
    DisposableEffect(gestures) { onDispose { gestures.reset() } }

    Box(
        modifier
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .semantics { contentDescription = "Trackpad" }
            .pointerInput(gestures) {
                awaitPointerEventScope {
                    try {
                        while (true) {
                            // A still finger sends no events: check for a hold every 50 ms.
                            val event = withTimeoutOrNull(50) { awaitPointerEvent() }
                            if (event == null) {
                                gestures.onHold(android.os.SystemClock.uptimeMillis())
                                continue
                            }
                            val time = event.changes.maxOf { it.uptimeMillis }
                            val down = event.changes
                                .filter { it.pressed }
                                .map {
                                    TrackpadGestures.Pointer(
                                        it.id.value,
                                        it.position.x / density,
                                        it.position.y / density,
                                    )
                                }
                            gestures.onFrame(time, down)
                            event.changes.forEach { it.consume() }
                        }
                    } finally {
                        gestures.reset()
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        if (hint)         Text(
            "Slide to move · tap to click\nHold still, or tap with two fingers: right-click\nTwo fingers slide: scroll · tap then slide: drag",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f),
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * Scroll strip on the right edge: slide along it to scroll (same direction as two-finger scrolling),
 * or tap its top / bottom to scroll one step.
 */
@Composable
private fun ScrollStrip(settings: TrackpadSettings, onEvent: (InputEvent) -> Unit, modifier: Modifier = Modifier) {
    val currentOnEvent by rememberUpdatedState(onEvent)
    val factor = TrackpadGestures.WHEEL_PER_DP * settings.scrollSpeed * (if (settings.naturalScroll) 1f else -1f)
    Box(
        modifier
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .semantics { contentDescription = "Scroll strip" }
            .pointerInput(factor) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    var travel = 0f
                    var remainder = 0f
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            if (travel < viewConfiguration.touchSlop) {
                                // Tap: top third scrolls up a step, bottom third down.
                                val y = change.position.y / size.height
                                if (y < 0.4f) currentOnEvent(InputEvent.Scroll(0, 120))
                                else if (y > 0.6f) currentOnEvent(InputEvent.Scroll(0, -120))
                            }
                            change.consume()
                            break
                        }
                        val dy = change.position.y - change.previousPosition.y
                        travel += kotlin.math.abs(dy)
                        if (travel >= viewConfiguration.touchSlop) {
                            val units = dy / density * factor + remainder
                            val whole = units.roundToInt()
                            remainder = units - whole
                            if (whole != 0) currentOnEvent(InputEvent.Scroll(0, whole))
                        }
                        change.consume()
                    }
                }
            },
    ) {
        Icon(
            PadIcons.ExpandLess, null,
            Modifier.align(Alignment.TopCenter).padding(top = 16.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Icon(
            PadIcons.ExpandMore, null,
            Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Press-and-hold button, so you can drag with one thumb here and a finger on the pad. */
@Composable
private fun MouseButtonPad(
    label: String,
    button: MouseButton,
    onEvent: (InputEvent) -> Unit,
    modifier: Modifier = Modifier,
    description: String = label,
) {
    val currentOnEvent by rememberUpdatedState(onEvent)
    var pressed by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Box(
        modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(12.dp))
            .background(if (pressed) colors.primaryContainer else colors.surfaceVariant)
            .border(1.dp, colors.outlineVariant, RoundedCornerShape(12.dp))
            .semantics { contentDescription = "$description mouse button" }
            .pointerInput(button) {
                awaitEachGesture {
                    awaitFirstDown().consume()
                    pressed = true
                    currentOnEvent(InputEvent.Button(button, down = true))
                    try {
                        waitForUpOrCancellation()?.consume()
                    } finally {
                        pressed = false
                        currentOnEvent(InputEvent.Button(button, down = false))
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        if (label.isNotEmpty()) Text(label, style = MaterialTheme.typography.titleSmall, color = colors.onSurfaceVariant)
    }
}
