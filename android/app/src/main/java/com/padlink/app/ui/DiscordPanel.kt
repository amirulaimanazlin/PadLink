package com.padlink.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.padlink.app.net.InputEvent
import com.padlink.app.net.PcStatus

/**
 * Discord on the PC: mute, deafen, join or leave a voice channel, pick the mic and speakers,
 * open it, and use this phone as the microphone. Discord doesn't let other apps see whether
 * you're muted, so the big buttons switch (mute ↔ unmute).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ColumnScope.DiscordPanel(
    status: PcStatus,
    micOn: Boolean,
    recentChannels: List<String>,
    onJoined: (String) -> Unit,
    onForget: (String) -> Unit,
    onDevices: () -> Unit,
    onMicSpeaker: () -> Unit,
    onDismissNotice: () -> Unit,
    send: (InputEvent) -> Unit,
) {
    var channel by rememberSaveable { mutableStateOf("") }
    fun join(name: String) {
        val n = name.trim()
        if (n.isEmpty()) return
        send(InputEvent.Discord("join", n))
        onJoined(n)
        channel = ""
    }

    Column(
        Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        status.notice?.let { notice ->
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(notice, Modifier.weight(1f), color = MaterialTheme.colorScheme.onErrorContainer)
                    TextButton(onClick = onDismissNotice) { Text("OK") }
                }
            }
        }

        Row(Modifier.fillMaxWidth().height(150.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            BigToggle("Mute", "Mic on / off", PadIcons.MicOff, Modifier.weight(1f)) { send(InputEvent.Discord("mute")) }
            BigToggle("Deafen", "Sound on / off", PadIcons.HeadsetOff, Modifier.weight(1f)) { send(InputEvent.Discord("deafen")) }
        }

        // ---------------------------------------------------------------- voice channel
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Voice channel", style = MaterialTheme.typography.titleMedium)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = channel,
                        onValueChange = { channel = it.take(80) },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        placeholder = { Text("Channel name") },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = { join(channel) }),
                    )
                    FilledTonalButton(onClick = { join(channel) }, enabled = channel.isNotBlank(), modifier = Modifier.height(56.dp)) {
                        Text("Join")
                    }
                }
                if (recentChannels.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        recentChannels.forEach { name ->
                            AssistChip(
                                onClick = { join(name) },
                                label = { Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                leadingIcon = { Icon(PadIcons.HeadsetMic, null, Modifier.size(18.dp)) },
                                trailingIcon = {
                                    Icon(PadIcons.Close, "Forget $name", Modifier.size(18.dp).clickable { onForget(name) })
                                },
                            )
                        }
                    }
                }
                Button(
                    onClick = { send(InputEvent.Discord("leave")) },
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) {
                    Icon(PadIcons.CallEnd, null, Modifier.size(22.dp))
                    Spacer(Modifier.size(8.dp))
                    Text("Leave the call")
                }
                Text(
                    "Join opens Discord's quick switcher and joins the best match for the name. " +
                        "For Leave, set it up once in Discord: Settings → Keybinds → Add a keybind → " +
                        "Disconnect From Voice Channel → press Ctrl+Shift+F9.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // ---------------------------------------------------------------- input / output
        val devices = status.audioDevices
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Input and output", style = MaterialTheme.typography.titleMedium)
                DeviceLine(PadIcons.HeadsetMic, "Mic", devices?.inputs?.firstOrNull { it.isDefault }?.name)
                DeviceLine(PadIcons.Speaker, "Sound", devices?.outputs?.firstOrNull { it.isDefault }?.name)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = onDevices) { Text("Change") }
                    OutlinedButton(onClick = onMicSpeaker) { Text(if (micOn) "Phone mic: on" else "Use this phone") }
                }
                Text(
                    "These are the PC's own mic and speakers. Discord follows them while its Input and Output device are set to Default." +
                        if (micOn) " The phone mic shows up here as CABLE Output while it's on." else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        OutlinedButton(onClick = { send(InputEvent.Discord("open")) }, Modifier.fillMaxWidth().height(52.dp)) {
            Icon(PadIcons.OpenInNew, null, Modifier.size(20.dp))
            Spacer(Modifier.size(8.dp))
            Text("Open Discord on the PC")
        }

        Text(
            "PadLink brings Discord to the front for a moment, presses its shortcut (Ctrl+Shift+M mutes, Ctrl+Shift+D deafens), then goes back to what you were using. Needs PadLink 1.5 on the PC.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(4.dp))
    }
}

@Composable
private fun DeviceLine(icon: ImageVector, label: String, name: String?) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.size(10.dp))
        Text(label, Modifier.padding(end = 10.dp), style = MaterialTheme.typography.labelLarge)
        Text(name ?: "—", maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun BigToggle(label: String, hint: String, icon: ImageVector, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxSize(),
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
    ) {
        Column(
            Modifier.padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(icon, null, Modifier.size(44.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
            Spacer(Modifier.height(8.dp))
            Text(label, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Text(hint, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSecondaryContainer)
        }
    }
}
