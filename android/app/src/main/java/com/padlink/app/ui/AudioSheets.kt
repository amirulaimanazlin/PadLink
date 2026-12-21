package com.padlink.app.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.padlink.app.audio.AudioLink
import com.padlink.app.lyrics.Lyrics
import com.padlink.app.lyrics.LyricsClient
import com.padlink.app.lyrics.currentLine
import com.padlink.app.net.AudioDevice
import com.padlink.app.net.AudioDevices
import com.padlink.app.net.InputEvent
import com.padlink.app.net.NowPlaying
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

// ---------------------------------------------------------------- lyrics

private sealed interface LyricsState {
    data object Loading : LyricsState
    data class Ready(val lyrics: Lyrics) : LyricsState
    data class Failed(val message: String) : LyricsState
}

/** Lyrics of what the PC is playing; timed lyrics follow the song. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LyricsSheet(nowPlaying: NowPlaying?, onSeek: ((Long) -> Unit)?, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.85f).padding(horizontal = 20.dp)) {
            if (nowPlaying == null || nowPlaying.title.isBlank()) {
                Text("Lyrics", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(12.dp))
                Text("Nothing is playing on the PC.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                return@Column
            }
            Text(nowPlaying.title, style = MaterialTheme.typography.titleLarge, maxLines = 2)
            if (nowPlaying.artist.isNotBlank()) {
                Text(nowPlaying.artist, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
            Spacer(Modifier.height(12.dp))

            var state by remember(nowPlaying.title, nowPlaying.artist) { mutableStateOf<LyricsState>(LyricsState.Loading) }
            var retry by remember { mutableStateOf(0) }
            LaunchedEffect(nowPlaying.title, nowPlaying.artist, retry) {
                state = LyricsState.Loading
                state = try {
                    LyricsState.Ready(withContext(Dispatchers.IO) {
                        LyricsClient.fetch(nowPlaying.title, nowPlaying.artist, nowPlaying.album, nowPlaying.durationMs)
                    })
                } catch (e: Exception) {
                    LyricsState.Failed("Couldn't reach the lyrics service. Check the phone's internet connection.")
                }
            }

            Box(Modifier.weight(1f).fillMaxWidth()) {
                when (val s = state) {
                    LyricsState.Loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                    is LyricsState.Failed -> Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(s.message, textAlign = TextAlign.Center)
                        TextButton(onClick = { retry++ }) { Text("Try again") }
                    }
                    is LyricsState.Ready -> when (val l = s.lyrics) {
                        is Lyrics.Synced -> SyncedLyrics(l, nowPlaying, onSeek)
                        is Lyrics.Plain -> Text(
                            l.text,
                            Modifier.verticalScroll(rememberScrollState()),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        Lyrics.Instrumental -> Text("Instrumental: no lyrics.", Modifier.align(Alignment.Center))
                        Lyrics.NotFound -> Text(
                            "No lyrics found for this one.",
                            Modifier.align(Alignment.Center),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            Text(
                "Lyrics from LRCLIB (lrclib.net). The song's name is sent there to look them up.",
                Modifier.padding(vertical = 10.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SyncedLyrics(lyrics: Lyrics.Synced, np: NowPlaying, onSeek: ((Long) -> Unit)?) {
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = SystemClock.elapsedRealtime()
            delay(200)
        }
    }
    val position = np.positionAt(now)
    val current = currentLine(lyrics.lines, position)
    val list = rememberLazyListState()
    // Keep the line being sung a little below the top.
    LaunchedEffect(current) { if (current >= 0) list.animateScrollToItem(maxOf(0, current - 2)) }

    LazyColumn(state = list, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (position < 0) {
            item {
                Text(
                    "The player doesn't say where it is in the song, so the lines can't follow along.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (onSeek != null) {
            item {
                Text(
                    "Tap a line to jump there.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        itemsIndexed(lyrics.lines) { i, line ->
            val isCurrent = i == current
            Text(
                line.text.ifBlank { "♪" },
                Modifier
                    .fillMaxWidth()
                    .then(if (onSeek != null) Modifier.clickable { onSeek(line.timeMs) } else Modifier)
                    .padding(vertical = 2.dp),
                style = if (isCurrent) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleMedium,
                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                color = when {
                    isCurrent -> MaterialTheme.colorScheme.primary
                    i < current -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                    else -> MaterialTheme.colorScheme.onSurface
                },
            )
        }
        item { Spacer(Modifier.height(200.dp)) }
    }
}

// ---------------------------------------------------------------- PC sound devices

/** Picks the PC's default speakers / headphones and microphone. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DevicesSheet(devices: AudioDevices?, send: (InputEvent) -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text("PC sound devices", style = MaterialTheme.typography.titleLarge)
            if (devices == null) {
                Text("Waiting for the PC… (it needs PadLink 1.3 or newer)", color = MaterialTheme.colorScheme.onSurfaceVariant)
                return@Column
            }
            Section("Play sound on", devices.outputs, "No speakers or headphones found.", send)
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            Section("Microphone", devices.inputs, "No microphones found.", send)
            Text(
                "Changes Windows' default device, for apps and calls alike.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun Section(title: String, items: List<AudioDevice>, empty: String, send: (InputEvent) -> Unit) {
    Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
    if (items.isEmpty()) Text(empty, color = MaterialTheme.colorScheme.onSurfaceVariant)
    items.forEach { d ->
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(enabled = !d.isDefault) { send(InputEvent.AudioDeviceSet(d.id)) }
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = d.isDefault, onClick = { if (!d.isDefault) send(InputEvent.AudioDeviceSet(d.id)) })
            Text(d.name, style = MaterialTheme.typography.bodyLarge)
        }
    }
}

// ---------------------------------------------------------------- phone as mic / speaker

/** Turns the phone into the PC's microphone and/or speaker, e.g. for Discord. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MicSpeakerSheet(state: AudioLink.State, onSet: (mic: Boolean, speaker: Boolean) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var pendingSpeaker by remember { mutableStateOf(false) }
    var denied by remember { mutableStateOf(false) }
    val askPermissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        val micOk = result[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        denied = !micOk
        if (micOk) onSet(true, pendingSpeaker)
    }
    fun setMic(on: Boolean) {
        if (!on) return onSet(false, state.speaker)
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (granted) return onSet(true, state.speaker)
        pendingSpeaker = state.speaker
        val perms = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33) perms += Manifest.permission.POST_NOTIFICATIONS
        askPermissions.launch(perms.toTypedArray())
    }
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { onSet(state.mic, true) }
    fun setSpeaker(on: Boolean) {
        val needsAsk = on && Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        if (needsAsk) askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS) else onSet(state.mic, on)
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Phone as mic / speaker", style = MaterialTheme.typography.titleLarge)
            Text(
                "Talk in Discord (or any app) through this phone, and hear the PC on it. Keeps working with the screen off.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            ToggleRow("Use this phone as the PC's microphone", state.mic, ::setMic)
            if (denied) Text("PadLink needs the microphone permission for this.", color = MaterialTheme.colorScheme.error)
            if (state.mic) MicStatus(state)

            ToggleRow("Play the PC's sound on this phone", state.speaker, ::setSpeaker)
            if (state.speaker) {
                Text(
                    when (state.speakerState) {
                        AudioLink.PcSide.On -> "Playing what ${state.speakerDevice.ifBlank { "the PC's speakers" }} plays. Turn the PC's own speakers down if you only want it here."
                        AudioLink.PcSide.Error -> "The PC couldn't capture its sound${state.error?.let { ": $it" } ?: "."}"
                        else -> "Connecting…"
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
                if (state.connected && state.receivedKBps >= 0) {
                    Text(
                        if (state.receivedKBps == 0) "Nothing arriving from the PC right now (is something playing there?)"
                        else "Receiving ${state.receivedKBps} KB/s · ${state.playerNote}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (state.mediaMuted) {
                    Text(
                        "This phone's media volume is at zero: turn it up with the volume keys.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            if (state.active && !state.connected && state.error != null) {
                Text(state.error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            if (state.mic && state.speaker) {
                Text(
                    "Tip: use headphones on the phone, or friends may hear themselves.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun MicStatus(state: AudioLink.State) {
    when (state.micState) {
        AudioLink.PcSide.On -> Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
            Column(Modifier.padding(14.dp)) {
                Text("Microphone is on.", fontWeight = FontWeight.Bold)
                Text("In Discord: Settings → Voice & Video → Input Device → “${state.micDevice.ifBlank { "CABLE Output" }}”.")
            }
        }
        AudioLink.PcSide.NoCable -> Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("One-time setup on the PC", fontWeight = FontWeight.Bold)
                when (state.cableSetup) {
                    "installing" -> Text("Installing VB-CABLE on the PC… Click Yes if Windows asks for permission there.")
                    "restart" -> Text("VB-CABLE is installed. Restart the PC to finish, then turn this on again.")
                    else -> {
                        Text(
                            "Windows needs a free driver, VB-CABLE, to add a microphone. Tap below, then click Yes on the PC: " +
                                "PadLink downloads it from VB-Audio and installs it. The mic turns on by itself when it's done."
                        )
                        if (state.cableSetup == "failed" && state.cableError.isNotBlank()) {
                            Text(state.cableError, color = MaterialTheme.colorScheme.error)
                        }
                        FilledTonalButton(onClick = AudioLink::requestCableSetup) { Text("Set up on the PC") }
                    }
                }
            }
        }
        AudioLink.PcSide.Error -> Text(
            "The PC couldn't start the microphone${state.error?.let { ": $it" } ?: "."}",
            color = MaterialTheme.colorScheme.error,
        )
        else -> Text("Connecting…", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
