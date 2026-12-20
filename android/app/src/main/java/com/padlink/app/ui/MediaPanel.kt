package com.padlink.app.ui

import android.os.SystemClock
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
    send: (InputEvent) -> Unit,
) {
    val players = status.players
    val shown = players?.let { pickPlayer(it, chosenPlayer) }

    Column(
        Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Spacer(Modifier.height(4.dp))
        if (players == null) {
            // A PC app older than 1.4: one player, through the media keys.
            NowPlayingCard(status.nowPlaying, null, send)
        } else {
            NowPlayingCard(shown?.info, shown, send)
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

/** The player the buttons control: title, app, progress (tap or drag to seek) and controls. */
@Composable
private fun NowPlayingCard(np: NowPlaying?, player: MediaPlayer?, send: (InputEvent) -> Unit) {
    fun control(action: MediaAction) =
        send(if (player != null) InputEvent.MediaControl(player.id, action) else InputEvent.Media(action))
    val playing = np?.playing == true

    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
    ) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 18.dp)) {
            if (np == null) {
                Text("Nothing playing", style = MaterialTheme.typography.titleLarge)
                Text(
                    "Start music or a video on the PC. These buttons work with most players.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.75f),
                )
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(PadIcons.MusicNote, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        listOf(np.app.ifBlank { "Player" }, if (playing) "Playing" else "Paused").joinToString(" · "),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    np.title.ifBlank { "Untitled" },
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (np.artist.isNotBlank()) {
                    Text(
                        np.artist,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.75f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Progress(np, player, send)
            }

            // On the tinted card, previous / next sit on plain surface so they stand out.
            val sideButtonColors = IconButtonDefaults.filledTonalIconButtonColors(
                containerColor = MaterialTheme.colorScheme.surface,
                contentColor = MaterialTheme.colorScheme.onSurface,
            )
            // Long videos and streams (10 min+) the player can seek in get "10 s back / ahead.
            val canSkip = player != null && player.canSeek && np != null &&
                np.durationMs >= SKIP_FROM_MS && np.positionMs >= 0
            fun skip(deltaMs: Long) {
                if (player == null || np == null) return
                val target = (np.positionAt(SystemClock.elapsedRealtime()) + deltaMs).coerceIn(0, np.durationMs)
                send(InputEvent.MediaSeek(player.id, target))
            }
            // Streams often can't skip tracks: leave the greyed-out buttons away then.
            val trackButtons = player == null || player.canPrevious || player.canNext
            val side = if (canSkip && trackButtons) 52.dp else 60.dp
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (canSkip) SkipButton(back = true, side, sideButtonColors) { skip(-SKIP_MS) }
                if (trackButtons) FilledTonalIconButton(
                    onClick = { control(MediaAction.Previous) },
                    Modifier.size(side),
                    enabled = player?.canPrevious != false,
                    colors = sideButtonColors,
                ) { Icon(PadIcons.SkipPrevious, "Previous track", Modifier.size(28.dp)) }
                FilledIconButton(onClick = { control(MediaAction.PlayPause) }, Modifier.size(if (canSkip && trackButtons) 76.dp else 84.dp)) {
                    Icon(if (playing) PadIcons.Pause else PadIcons.Play, if (playing) "Pause" else "Play", Modifier.size(42.dp))
                }
                if (trackButtons) FilledTonalIconButton(
                    onClick = { control(MediaAction.Next) },
                    Modifier.size(side),
                    enabled = player?.canNext != false,
                    colors = sideButtonColors,
                ) { Icon(PadIcons.SkipNext, "Next track", Modifier.size(28.dp)) }
                if (canSkip) SkipButton(back = false, side, sideButtonColors) { skip(SKIP_MS) }
            }
        }
    }
}

/** How far into the track; a slider to seek when the player allows it. */
@Composable
private fun Progress(np: NowPlaying, player: MediaPlayer?, send: (InputEvent) -> Unit) {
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
    val position = if (dragging) dragTo.toLong() else np.positionAt(now)
    val seekable = player?.canSeek == true

    Spacer(Modifier.height(4.dp))
    Slider(
        value = position.toFloat().coerceIn(0f, np.durationMs.toFloat()),
        onValueChange = { dragging = true; dragTo = it },
        onValueChangeFinished = {
            if (player != null) send(InputEvent.MediaSeek(player.id, dragTo.toLong()))
            dragging = false
        },
        valueRange = 0f..np.durationMs.toFloat(),
        enabled = seekable,
        modifier = Modifier.height(28.dp).semantics { contentDescription = "Position in the track" },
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

/** "10 s back" / "10 s ahead": a circular arrow with 10 inside. */
@Composable
private fun SkipButton(
    back: Boolean,
    size: androidx.compose.ui.unit.Dp,
    colors: androidx.compose.material3.IconButtonColors,
    onClick: () -> Unit,
) {
    FilledTonalIconButton(onClick = onClick, Modifier.size(size), colors = colors) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                if (back) PadIcons.Replay else PadIcons.Forward,
                if (back) "Back 10 seconds" else "Ahead 10 seconds",
                Modifier.size(32.dp),
            )
            Text(
                "10",
                Modifier.padding(top = 4.dp),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}
