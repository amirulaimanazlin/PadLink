package com.padlink.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.padlink.app.TrackpadSettings
import kotlin.math.roundToInt

/** Trackpad and remote preferences. Changes apply straight away and are remembered. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsSheet(
    trackpad: TrackpadSettings,
    onTrackpad: (TrackpadSettings) -> Unit,
    volumeKeys: Boolean,
    onVolumeKeys: (Boolean) -> Unit,
    tabs: TabLayout,
    onTabs: (TabLayout) -> Unit,
    companion: com.padlink.app.CompanionSettings,
    onCompanion: (com.padlink.app.CompanionSettings) -> Unit,
    updates: @Composable () -> Unit,
    pcName: String,
    latencyMs: Long?,
    onDisconnect: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text("Settings", style = MaterialTheme.typography.titleLarge)
            // The PC this phone is connected to, and the way to disconnect (the PC bar used to have it).
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(PadIcons.Monitor, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(pcName, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    Text("Encrypted" + (latencyMs?.let { " · $it ms" } ?: ""), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                androidx.compose.material3.OutlinedButton(onClick = onDisconnect) { Text("Disconnect") }
            }
            HorizontalDivider(Modifier.padding(vertical = 6.dp))

            SpeedSlider("Pointer speed", trackpad.pointerSpeed) { onTrackpad(trackpad.copy(pointerSpeed = it)) }
            SpeedSlider("Scroll speed", trackpad.scrollSpeed) { onTrackpad(trackpad.copy(scrollSpeed = it)) }
            SwitchRow(
                "Natural scrolling",
                "Content follows your fingers, like on a phone. Off: like a mouse wheel.",
                trackpad.naturalScroll,
            ) { onTrackpad(trackpad.copy(naturalScroll = it)) }
            SwitchRow(
                "Left-handed",
                "Puts the scroll strip on the left and swaps the Left / Right buttons' places.",
                trackpad.leftHanded,
            ) { onTrackpad(trackpad.copy(leftHanded = it)) }
            SwitchRow(
                "Drag to seek",
                "On the Media tab, the track only moves when you drag its handle, so a stray tap can't skip ahead.",
                trackpad.dragToSeek,
            ) { onTrackpad(trackpad.copy(dragToSeek = it)) }
            SwitchRow(
                "Volume buttons control the PC",
                "On the Slides tab they always change slides.",
                volumeKeys,
                onVolumeKeys,
            )
            TextButton(onClick = { onTrackpad(TrackpadSettings(leftHanded = trackpad.leftHanded, dragToSeek = trackpad.dragToSeek)) }) {
                Text("Reset speeds and scrolling")
            }
            HorizontalDivider(Modifier.padding(vertical = 6.dp))
            TabLayoutSection(tabs, onTabs)
            HorizontalDivider(Modifier.padding(vertical = 6.dp))
            CompanionSection(companion, onCompanion)
            HorizontalDivider(Modifier.padding(vertical = 6.dp))
            updates()
            Text(
                "\"Start with Windows\", \"Allow power controls\" and the PC's own \"Check for updates\" are in PadLink's tray icon menu on the PC.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SpeedSlider(label: String, value: Float, onChange: (Float) -> Unit) {
    Column {
        Row(Modifier.fillMaxWidth()) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            Text("${(value * 100).roundToInt()}%", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Slider(
            value = value,
            onValueChange = { onChange((it * 20).roundToInt() / 20f) }, // steps of 5%
            valueRange = TrackpadSettings.MIN_SPEED..TrackpadSettings.MAX_SPEED,
            modifier = Modifier.semantics { contentDescription = label },
        )
    }
}

@Composable
private fun SwitchRow(title: String, detail: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    // The whole row toggles, not just the switch.
    Row(
        Modifier.fillMaxWidth().toggleable(value = checked, role = Role.Switch, onValueChange = onChange).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}
