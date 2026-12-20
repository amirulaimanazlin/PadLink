package com.padlink.app.ui

import android.os.SystemClock
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.padlink.app.net.InputEvent
import com.padlink.app.net.MediaAction
import com.padlink.app.net.Modifier as KeyMod
import com.padlink.app.net.PcStatus
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

// ---------------------------------------------------------------- media

@Composable
fun ColumnScope.MediaPanel(
    status: PcStatus,
    volumeKeysControlPc: Boolean,
    setVolumeKeysControlPc: (Boolean) -> Unit,
    extras: @Composable () -> Unit = {},
    send: (InputEvent) -> Unit,
) {
    fun media(action: MediaAction) = send(InputEvent.Media(action))
    val playing = status.nowPlaying?.playing == true

    Spacer(Modifier.height(16.dp))
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp)) {
            val np = status.nowPlaying
            Text(
                np?.title?.ifBlank { null } ?: "Nothing playing",
                style = MaterialTheme.typography.titleLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val sub = listOfNotNull(np?.artist?.ifBlank { null }, np?.app?.ifBlank { null }).joinToString(" · ")
            Text(
                sub.ifBlank { "Start music or a video on the PC; these buttons work with most players." },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
    Spacer(Modifier.height(10.dp))
    extras()

    Spacer(Modifier.weight(1f))
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FilledTonalIconButton(onClick = { media(MediaAction.Previous) }, Modifier.size(64.dp)) {
            Icon(PadIcons.SkipPrevious, "Previous track", Modifier.size(32.dp))
        }
        FilledIconButton(onClick = { media(MediaAction.PlayPause) }, Modifier.size(96.dp)) {
            Icon(if (playing) PadIcons.Pause else PadIcons.Play, if (playing) "Pause" else "Play", Modifier.size(48.dp))
        }
        FilledTonalIconButton(onClick = { media(MediaAction.Next) }, Modifier.size(64.dp)) {
            Icon(PadIcons.SkipNext, "Next track", Modifier.size(32.dp))
        }
    }
    Spacer(Modifier.height(8.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
        IconButton(onClick = { media(MediaAction.Stop) }) { Icon(PadIcons.Stop, "Stop") }
    }
    Spacer(Modifier.weight(1f))

    VolumeRow(status, send)

    Spacer(Modifier.height(8.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Phone volume buttons control the PC", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked = volumeKeysControlPc, onCheckedChange = setVolumeKeysControlPc)
    }
}

@Composable
private fun VolumeRow(status: PcStatus, send: (InputEvent) -> Unit) {
    val level = status.volume
    if (level == null) {
        Text(
            "PadLink can't see any speakers on the PC.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    // While dragging, show the finger's value rather than the (slightly delayed) PC value.
    var dragging by rememberSaveable { mutableStateOf(false) }
    var local by rememberSaveable { mutableFloatStateOf(level.toFloat()) }
    val shown = if (dragging) local else level.toFloat()

    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { send(InputEvent.Media(MediaAction.Mute)) }) {
            Icon(
                if (status.muted) PadIcons.VolumeOff else PadIcons.VolumeUp,
                if (status.muted) "Unmute" else "Mute",
            )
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
            modifier = Modifier
                .weight(1f)
                .semantics { contentDescription = "PC volume" },
        )
        Spacer(Modifier.width(8.dp))
        Text(
            if (status.muted) "Muted" else "${shown.roundToInt()}%",
            Modifier.width(56.dp),
            style = MaterialTheme.typography.labelLarge,
            textAlign = TextAlign.End,
        )
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedButton(onClick = { send(InputEvent.Media(MediaAction.VolumeDown)) }, Modifier.weight(1f)) {
            Icon(PadIcons.VolumeDown, null)
            Spacer(Modifier.width(6.dp))
            Text("Quieter")
        }
        OutlinedButton(onClick = { send(InputEvent.Media(MediaAction.VolumeUp)) }, Modifier.weight(1f)) {
            Icon(PadIcons.VolumeUp, null)
            Spacer(Modifier.width(6.dp))
            Text("Louder")
        }
    }
}

// ---------------------------------------------------------------- slides

/** A presentation clicker for PowerPoint, Google Slides, Keynote-style apps and PDFs. */
@Composable
fun ColumnScope.SlidesPanel(send: (InputEvent) -> Unit) {
    fun key(name: String, vararg mods: KeyMod) = send(InputEvent.Key(name, mods.toSet()))

    // Talk timer: starts when the slideshow starts; tap it to reset.
    var startedAt by rememberSaveable { mutableLongStateOf(0L) }
    var now by rememberSaveable { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(startedAt) {
        while (startedAt != 0L) {
            now = SystemClock.elapsedRealtime()
            delay(500)
        }
    }
    fun start() {
        if (startedAt == 0L) startedAt = SystemClock.elapsedRealtime()
    }

    Spacer(Modifier.height(12.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SmallKey("Start", Modifier.weight(1f)) { key("f5"); start() }
        SmallKey("From here", Modifier.weight(1f)) { key("f5", KeyMod.Shift); start() }
        SmallKey("Black", Modifier.weight(1f)) { key("b") }
        SmallKey("End", Modifier.weight(1f)) { key("escape"); startedAt = 0L }
    }

    Spacer(Modifier.height(12.dp))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            if (startedAt == 0L) "Timer starts with the slideshow" else formatElapsed(now - startedAt),
            Modifier
                .weight(1f)
                .clickable { startedAt = 0L },
            style = if (startedAt == 0L) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            "Volume buttons:\nup = next, down = back",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.End,
        )
    }

    Spacer(Modifier.height(12.dp))
    BigKey("Next", PadIcons.ChevronRight, Modifier.weight(1f), primary = true) { key("pagedown") }
    Spacer(Modifier.height(12.dp))
    BigKey("Back", PadIcons.ChevronLeft, Modifier.height(110.dp), primary = false) { key("pageup") }
}

@Composable
private fun SmallKey(label: String, modifier: Modifier, onClick: () -> Unit) {
    FilledTonalButton(onClick = onClick, modifier = modifier, contentPadding = androidx.compose.foundation.layout.PaddingValues(4.dp)) {
        Text(label, maxLines = 1)
    }
}

@Composable
private fun BigKey(label: String, icon: ImageVector, modifier: Modifier, primary: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(24.dp)
    val content: @Composable () -> Unit = {
        Icon(icon, null, Modifier.size(40.dp))
        Spacer(Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.headlineSmall)
    }
    if (primary) {
        Button(onClick = onClick, modifier = modifier.fillMaxWidth(), shape = shape) { content() }
    } else {
        FilledTonalButton(onClick = onClick, modifier = modifier.fillMaxWidth(), shape = shape) { content() }
    }
}

private fun formatElapsed(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}
