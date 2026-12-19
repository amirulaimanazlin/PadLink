package com.padlink.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.padlink.app.update.AppUpdater.State
import com.padlink.app.update.Release

/** Shown at the top of the screens when a newer PadLink is out. */
@Composable
fun UpdateBanner(state: State, onInstall: (Release) -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val release = when (state) {
        is State.Available -> state.release
        is State.Downloading -> state.release
        is State.Failed -> state.release
        else -> return
    }
    Card(
        modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
    ) {
        Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("PadLink ${release.version} is available", style = MaterialTheme.typography.titleSmall)
                when (state) {
                    is State.Downloading -> Text("Downloading…", style = MaterialTheme.typography.bodySmall)
                    is State.Failed -> Text(state.message, style = MaterialTheme.typography.bodySmall)
                    else -> {}
                }
            }
            if (state !is State.Downloading) {
                TextButton(onClick = onDismiss) { Text("Later") }
                Button(onClick = { onInstall(release) }) { Text("Update") }
            }
        }
    }
}

/** The "Updates" part of Settings, with the Check for updates button. */
@Composable
fun UpdateSection(currentVersion: String, state: State, onCheck: () -> Unit, onInstall: (Release) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Updates", style = MaterialTheme.typography.titleSmall)
        val status = when (state) {
            State.Idle -> "Version $currentVersion. PadLink checks for updates by itself."
            State.Checking -> "Checking…"
            State.UpToDate -> "Version $currentVersion is the latest."
            State.CheckFailed -> "Couldn't check for updates. Are you online?"
            is State.Available -> "Version ${state.release.version} is available (you have $currentVersion)."
            is State.Downloading -> "Downloading version ${state.release.version}…"
            is State.Failed -> state.message
        }
        Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onCheck, enabled = state !is State.Checking && state !is State.Downloading) {
                Text("Check for updates")
            }
            val release = (state as? State.Available)?.release ?: (state as? State.Failed)?.release
            if (release != null) Button(onClick = { onInstall(release) }) { Text("Update") }
        }
    }
}
