package com.padlink.app.ui

import android.graphics.BitmapFactory
import android.os.SystemClock
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.layout.layout
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.material3.SliderDefaults
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.padlink.app.net.InputEvent
import com.padlink.app.net.MediaAction
import com.padlink.app.net.MediaPlayer
import com.padlink.app.net.NowPlaying
import com.padlink.app.net.PcStatus
import com.padlink.app.net.pickPlayer
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/**
 * The Media tab, top to bottom: the player being controlled (with progress), the PC's other
 * players (each with its own play / pause; tap one to control it), the Lyrics / PC sound /
 * mic-and-speaker tools, and the PC's volume. Scrolls on small screens.
 */
@Composable
fun ColumnScope.MediaPanel(
    status: PcStatus,
    chosenPlayer: String?,
    onChoosePlayer: (String) -> Unit,
    volumeKeysControlPc: Boolean,
    setVolumeKeysControlPc: (Boolean) -> Unit,
    audioOn: Boolean,
    onLyrics: () -> Unit,
    onDevices: () -> Unit,
    onMicSpeaker: () -> Unit,
    dragToSeek: Boolean = true,
    send: (InputEvent) -> Unit,
) {
    val players = status.players
    val shown = players?.let { pickPlayer(it, chosenPlayer) }
    val art = shown?.art?.let { status.art[it] }
    val cover = remember(art) {
        art?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }.getOrNull() }
    }
    val page = MaterialTheme.colorScheme.surface

    Box(
        Modifier.weight(1f).fillMaxWidth()
            // Reach past the screen's side margins, so the backdrop fills the width.
            .layout { m, c ->
                val extra = 12.dp.roundToPx()
                val p = m.measure(c.copy(minWidth = c.maxWidth + 2 * extra, maxWidth = c.maxWidth + 2 * extra))
                layout(c.maxWidth, p.height) { p.place(-extra, 0) }
            },
    ) {
      // The cover, blurred, behind the whole page (blur needs Android 12+; older phones get it dimmed).
      if (cover != null) {
        Image(cover, null, Modifier.matchParentSize().blur(22.dp), contentScale = ContentScale.Crop)
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(page.copy(alpha = 0.2f), page.copy(alpha = 0.45f), page.copy(alpha = 0.85f)))))
      }
      Column(
        Modifier.fillMaxSize().padding(horizontal = 12.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Spacer(Modifier.height(4.dp))
        if (players == null) {
            // A PC app older than 1.4: one player, through the media keys.
            NowPlayingCard(status.nowPlaying, null, send, dragToSeek = dragToSeek)
        } else {
            NowPlayingCard(shown?.info, shown, send, cover = cover, dragToSeek = dragToSeek)
            val others = players.filter { it.id != shown?.id }
            if (others.isNotEmpty()) {
                Text(
                    "Also on the PC",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 4.dp, top = 4.dp),
                )
                others.forEach { p -> OtherPlayerRow(p, onSelect = { onChoosePlayer(p.id) }, send) }
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ToolTile(PadIcons.Lyrics, "Lyrics", Modifier.weight(1f), onClick = onLyrics)
            ToolTile(PadIcons.Speaker, "PC sound", Modifier.weight(1f), onClick = onDevices)
            ToolTile(PadIcons.HeadsetMic, "Mic / speaker", Modifier.weight(1f), on = audioOn, onClick = onMicSpeaker)
        }

        VolumeCard(status, volumeKeysControlPc, setVolumeKeysControlPc, send)
        Spacer(Modifier.height(4.dp))
    }
    }
}

/**
 * The player the buttons control, styled like a phone's lock-screen player: the album cover big,
 * with the title on it, then a slim position bar and round see-through buttons.
 */
@Composable
private fun NowPlayingCard(
    np: NowPlaying?,
    player: MediaPlayer?,
    send: (InputEvent) -> Unit,
    cover: ImageBitmap? = null,
    dragToSeek: Boolean = true,
) {
    fun control(action: MediaAction) =
        send(if (player != null) InputEvent.MediaControl(player.id, action) else InputEvent.Media(action))
    // Where the last skip went (target, when). Players like Chrome keep reporting the old position for a
    // while after a seek, so the next skip counts from here until the reported one catches up (or 15 s).
    var skipped by remember(player?.id) { mutableStateOf<Pair<Long, Long>?>(null) }
    val playing = np?.playing == true
    val onArt = Color.White

    if (np == null) {
        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 18.dp)) {
                Text("Nothing playing", style = MaterialTheme.typography.titleLarge)
                Text(
                    "Start music or a video on the PC. These buttons work with most players.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.75f),
                )
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    RoundButton(PadIcons.SkipPrevious, "Previous track", MaterialTheme.colorScheme.onSecondaryContainer) { control(MediaAction.Previous) }
                    RoundButton(PadIcons.Play, "Play", MaterialTheme.colorScheme.onSecondaryContainer) { control(MediaAction.PlayPause) }
                    RoundButton(PadIcons.SkipNext, "Next track", MaterialTheme.colorScheme.onSecondaryContainer) { control(MediaAction.Next) }
                }
            }
        }
        return
    }

    val reported = np
    LaunchedEffect(reported, skipped) {
        val s = skipped ?: return@LaunchedEffect
        val expected = reported.copy(positionMs = s.first, receivedAt = s.second)
        while (true) {
            val now = SystemClock.elapsedRealtime()
            if (now - s.second > 15_000 || kotlin.math.abs(reported.positionAt(now) - expected.positionAt(now)) < 2_500) { skipped = null; break }
            delay(500)
        }
    }
    @Suppress("NAME_SHADOWING")
    val np = skipped?.let { np.copy(positionMs = it.first, receivedAt = it.second) } ?: np

    // Long videos and streams (10 min+) the player can seek in get 10 s back / ahead.
    val canSkip = player != null && player.canSeek && np.durationMs >= SKIP_FROM_MS && np.positionMs >= 0
    fun skip(deltaMs: Long) {
        if (player == null) return
        val target = (np.positionAt(SystemClock.elapsedRealtime()) + deltaMs).coerceIn(0, np.durationMs)
        send(InputEvent.MediaSeek(player.id, target))
        skipped = target to SystemClock.elapsedRealtime()
    }
    // Double-tap the cover's left or right half: 10 s back / ahead, or the previous / next track.
    var flash by remember { mutableStateOf<Pair<Boolean, Long>?>(null) } // (forward, when)
    LaunchedEffect(flash) { if (flash != null) { delay(600); flash = null } }
    fun doubleTap(forward: Boolean) {
        if (canSkip) skip(if (forward) SKIP_MS else -SKIP_MS)
        else control(if (forward) MediaAction.Next else MediaAction.Previous)
        flash = forward to SystemClock.elapsedRealtime()
    }
    val latestDoubleTap = rememberUpdatedState<(Boolean) -> Unit> { doubleTap(it) }

    // The cover, square, with the title over a dark fade at its foot.
    Box(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp).aspectRatio(1f).clip(RoundedCornerShape(28.dp))
            .background(Brush.linearGradient(listOf(MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.tertiaryContainer)))
            .pointerInput(Unit) {
                // Always the latest position and player, not the ones from when the tab opened.
                detectTapGestures(onDoubleTap = { offset -> latestDoubleTap.value(offset.x > size.width / 2) })
            },
    ) {
        if (cover != null) {
            Image(cover, "Album cover", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            Icon(PadIcons.MusicNote, null, Modifier.align(Alignment.Center).size(120.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.35f))
        }
        Box(
            Modifier.fillMaxWidth().fillMaxHeight(0.5f).align(Alignment.BottomCenter)
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.72f)))),
        )
        Column(
            Modifier.align(Alignment.BottomCenter).padding(horizontal = 20.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                np.title.ifBlank { "Untitled" },
                color = onArt,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (np.artist.isNotBlank()) {
                Text(
                    np.artist,
                    color = onArt.copy(alpha = 0.85f),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        flash?.let { (forward, _) ->
            Box(
                Modifier.fillMaxHeight().fillMaxWidth(0.5f).align(if (forward) Alignment.CenterEnd else Alignment.CenterStart)
                    .background(Color.Black.copy(alpha = 0.28f)),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        if (canSkip) (if (forward) PadIcons.Forward else PadIcons.Replay) else (if (forward) PadIcons.SkipNext else PadIcons.SkipPrevious),
                        null, Modifier.size(52.dp), tint = Color.White,
                    )
                    if (canSkip) Text(if (forward) "+10 s" else "−10 s", color = Color.White, fontWeight = FontWeight.Bold)
                }
            }
        }
    }

    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
        Spacer(Modifier.height(10.dp))
        Text(
            listOf(np.app.ifBlank { "Player" }, if (playing) "Playing" else "Paused").joinToString(" · "),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f),
        )
        // Dragging the bar replaces any skip still being remembered.
        Progress(np, player, { e -> if (e is InputEvent.MediaSeek) skipped = null; send(e) }, dragToSeek)

        // Streams often can't skip tracks: leave the greyed-out buttons away then.
        val trackButtons = player == null || player.canPrevious || player.canNext
        val tint = MaterialTheme.colorScheme.onSurface
        Row(
            Modifier.fillMaxWidth().padding(top = 6.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (canSkip) RoundButton(PadIcons.Replay, "Back 10 seconds", tint, badge = "10") { skip(-SKIP_MS) }
            if (trackButtons) RoundButton(PadIcons.SkipPrevious, "Previous track", tint, enabled = player?.canPrevious != false) { control(MediaAction.Previous) }
            RoundButton(if (playing) PadIcons.Pause else PadIcons.Play, if (playing) "Pause" else "Play", tint, big = true) { control(MediaAction.PlayPause) }
            if (trackButtons) RoundButton(PadIcons.SkipNext, "Next track", tint, enabled = player?.canNext != false) { control(MediaAction.Next) }
            if (canSkip) RoundButton(PadIcons.Forward, "Ahead 10 seconds", tint, badge = "10") { skip(SKIP_MS) }
        }
    }
}

/** A round, see-through button, as on a lock-screen player. */
@Composable
private fun RoundButton(
    icon: ImageVector,
    label: String,
    tint: Color,
    big: Boolean = false,
    enabled: Boolean = true,
    badge: String? = null,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        color = tint.copy(alpha = if (big) 0.18f else 0.10f),
        contentColor = tint.copy(alpha = if (enabled) 1f else 0.35f),
        modifier = Modifier.size(if (big) 76.dp else 62.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, label, Modifier.size(if (big) 38.dp else if (badge != null) 34.dp else 30.dp))
            if (badge != null) Text(badge, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
        }
    }
}

/** How far into the track; a slider to seek when the player allows it. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun Progress(np: NowPlaying, player: MediaPlayer?, send: (InputEvent) -> Unit, dragToSeek: Boolean) {
    if (np.durationMs <= 0 || np.positionMs < 0) return
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(np.playing) {
        while (np.playing) {
            now = SystemClock.elapsedRealtime()
            delay(500)
        }
    }
    var dragging by remember { mutableStateOf(false) }
    var dragTo by remember { mutableFloatStateOf(0f) }
    // A tap on the bar gives one or two value changes; a drag gives many. With "drag to seek", taps do nothing.
    var moves by remember { mutableStateOf(0) }
    val position = if (dragging) dragTo.toLong() else np.positionAt(now)
    val seekable = player?.canSeek == true

    Spacer(Modifier.height(4.dp))
    Slider(
        value = position.toFloat().coerceIn(0f, np.durationMs.toFloat()),
        onValueChange = { dragging = true; dragTo = it; moves++ },
        onValueChangeFinished = {
            if (player != null && (!dragToSeek || moves >= 3)) send(InputEvent.MediaSeek(player.id, dragTo.toLong()))
            dragging = false
            moves = 0
        },
        valueRange = 0f..np.durationMs.toFloat(),
        enabled = seekable,
        modifier = Modifier.height(30.dp).semantics { contentDescription = "Position in the track" },
        colors = SliderDefaults.colors(
            activeTrackColor = MaterialTheme.colorScheme.onSurface,
            inactiveTrackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.25f),
            disabledActiveTrackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
            disabledInactiveTrackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.2f),
        ),
        thumb = {
            // A ring on a dot, bigger while dragging.
            val d = if (dragging) 26.dp else 20.dp
            Box(
                Modifier.size(d).clip(CircleShape).background(MaterialTheme.colorScheme.surface)
                    .border(3.dp, MaterialTheme.colorScheme.onSurface, CircleShape),
            )
        },
        track = { state ->
            SliderDefaults.Track(
                sliderState = state,
                modifier = Modifier.height(4.dp),
                enabled = seekable,
                colors = SliderDefaults.colors(
                    activeTrackColor = MaterialTheme.colorScheme.onSurface,
                    inactiveTrackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.25f),
                    disabledActiveTrackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                    disabledInactiveTrackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.2f),
                ),
                drawStopIndicator = null,
                thumbTrackGapSize = 0.dp,
            )
        },
    )
    Row(Modifier.fillMaxWidth()) {
        Text(clock(position), style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
        Text(clock(np.durationMs), style = MaterialTheme.typography.labelMedium)
    }
}

private fun clock(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

/** Another player: its own play / pause, and a tap makes it the one the big buttons control. */
@Composable
private fun OtherPlayerRow(p: MediaPlayer, onSelect: () -> Unit, send: (InputEvent) -> Unit) {
    OutlinedCard(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onSelect)) {
        Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    p.info.title.ifBlank { "Untitled" },
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    listOfNotNull(p.info.app.ifBlank { null }, p.info.artist.ifBlank { null }, if (p.info.playing) "Playing" else "Paused")
                        .joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            FilledTonalIconButton(onClick = { send(InputEvent.MediaControl(p.id, MediaAction.PlayPause)) }) {
                Icon(
                    if (p.info.playing) PadIcons.Pause else PadIcons.Play,
                    if (p.info.playing) "Pause ${p.info.app}" else "Play ${p.info.app}",
                )
            }
        }
    }
}

@Composable
private fun ToolTile(icon: ImageVector, label: String, modifier: Modifier, on: Boolean = false, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        modifier = modifier.height(76.dp),
        shape = RoundedCornerShape(16.dp),
        color = if (on) colors.primaryContainer else colors.surfaceVariant,
        border = if (on) BorderStroke(2.dp, colors.primary) else null,
    ) {
        Box {
            Column(
                Modifier.fillMaxWidth().padding(8.dp).align(Alignment.Center),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(icon, null, Modifier.size(26.dp))
                Spacer(Modifier.height(4.dp))
                Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1, textAlign = TextAlign.Center)
            }
            if (on) {
                // A dot: the phone is the PC's mic / speaker right now.
                Surface(Modifier.align(Alignment.TopEnd).padding(10.dp).size(8.dp), shape = CircleShape, color = colors.primary) {}
            }
        }
    }
}

@Composable
private fun VolumeCard(status: PcStatus, volumeKeysControlPc: Boolean, setVolumeKeysControlPc: (Boolean) -> Unit, send: (InputEvent) -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Text("PC volume", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = 8.dp, top = 4.dp))
            val level = status.volume
            if (level == null) {
                // The PC couldn't read its volume: the volume keys still work.
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { send(InputEvent.Media(MediaAction.Mute)) }) { Icon(PadIcons.VolumeOff, "Mute") }
                    IconButton(onClick = { send(InputEvent.Media(MediaAction.VolumeDown)) }) { Icon(PadIcons.Remove, "Quieter") }
                    Text(
                        "Level unknown",
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    IconButton(onClick = { send(InputEvent.Media(MediaAction.VolumeUp)) }) { Icon(PadIcons.Add, "Louder") }
                }
            } else {
                // While dragging, show the finger's value rather than the (slightly delayed) PC value.
                var dragging by rememberSaveable { mutableStateOf(false) }
                var local by rememberSaveable { mutableFloatStateOf(level.toFloat()) }
                val shown = if (dragging) local else level.toFloat()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { send(InputEvent.Media(MediaAction.Mute)) }) {
                        Icon(if (status.muted) PadIcons.VolumeOff else PadIcons.VolumeUp, if (status.muted) "Unmute" else "Mute")
                    }
                    IconButton(onClick = { send(InputEvent.Media(MediaAction.VolumeDown)) }) {
                        Icon(PadIcons.Remove, "Quieter")
                    }
                    Slider(
                        value = shown,
                        onValueChange = {
                            dragging = true
                            local = it
                            send(InputEvent.VolumeSet(it.roundToInt()))
                        },
                        onValueChangeFinished = { dragging = false },
                        valueRange = 0f..100f,
                        modifier = Modifier.weight(1f).semantics { contentDescription = "PC volume" },
                    )
                    IconButton(onClick = { send(InputEvent.Media(MediaAction.VolumeUp)) }) {
                        Icon(PadIcons.Add, "Louder")
                    }
                    Text(
                        if (status.muted) "Muted" else "${shown.roundToInt()}%",
                        Modifier.width(48.dp),
                        style = MaterialTheme.typography.labelLarge,
                        textAlign = TextAlign.End,
                    )
                }
            }
            Row(Modifier.padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Phone volume buttons control the PC", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Switch(checked = volumeKeysControlPc, onCheckedChange = setVolumeKeysControlPc)
            }
        }
    }
}

private const val SKIP_MS = 10_000L
private const val SKIP_FROM_MS = 10 * 60_000L

