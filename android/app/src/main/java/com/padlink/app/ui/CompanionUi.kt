package com.padlink.app.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.padlink.app.CompanionSettings
import com.padlink.app.companion.Transfer

/** Settings › Companion: stay connected in the background, and what the PC does when you leave. */
@Composable
fun CompanionSection(settings: CompanionSettings, onChange: (CompanionSettings) -> Unit) {
    val context = LocalContext.current
    val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    fun wantNotifications() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    // Re-checked when the screen comes back from Android's battery settings.
    var batteryFree by remember { mutableStateOf(true) }
    LaunchedEffect(settings) {
        batteryFree = context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Companion", style = MaterialTheme.typography.titleMedium)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Stay connected in the background", style = MaterialTheme.typography.bodyLarge)
                Text(
                    "Keeps PadLink connected with a quiet notification, so the PC can ring this phone, send it files, and notice when you leave. Uses a little more battery.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(12.dp))
            Switch(checked = settings.stayConnected, onCheckedChange = {
                if (it) wantNotifications()
                onChange(settings.copy(stayConnected = it))
            })
        }
        if (settings.stayConnected && !batteryFree) {
            OutlinedButton(onClick = {
                runCatching {
                    context.startActivity(
                        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))
                    )
                }
            }) { Text("Let PadLink run in the background") }
        }

        Spacer(Modifier.height(4.dp))
        Text("When I walk away with my phone, the PC should", style = MaterialTheme.typography.bodyLarge)
        // Two rows of two, so every label fits.
        listOf(listOf("none" to "Do nothing", "lock" to "Lock"), listOf("sleep" to "Sleep", "shutdown" to "Shut down")).forEach { row ->
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { (id, label) ->
                FilterChip(
                    selected = settings.awayAction == id,
                    onClick = {
                        if (id != "none") wantNotifications()
                        // Noticing you left needs the background connection.
                        onChange(settings.copy(awayAction = id, stayConnected = settings.stayConnected || id != "none"))
                    },
                    label = { Text(label, Modifier.fillMaxWidth(), textAlign = TextAlign.Center, maxLines = 1) },
                    modifier = Modifier.weight(1f),
                )
            }
          }
        }
        Text(
            "Only when your phone leaves the Wi-Fi for 30 s. Tapping Disconnect, or the connection dropping while your phone is still on the Wi-Fi, doesn't count. Sleep and Shut down first show a 30 s countdown on the PC that you can cancel, and need \"Allow power controls\" on (otherwise the PC locks).",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            "Also: share a link, text or files to PadLink to send them to the PC; on the PC, right-click files › Send to › Phone (PadLink), or use the tray menu's Send files and Ring my phone.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Files and links going to or coming from the PC, newest first. */
@Composable
fun TransfersStrip(items: List<Transfer>, onOpen: (Transfer) -> Unit, onDismiss: (Transfer) -> Unit) {
    if (items.isEmpty()) return
    Card(
        Modifier.fillMaxWidth().padding(bottom = 8.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 6.dp)) {
            items.take(3).forEach { t ->
                Row(
                    Modifier.fillMaxWidth().clickable(enabled = t.uri != null) { onOpen(t) }.padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        if (t.outgoing) PadIcons.Upload else PadIcons.Download, null, Modifier.size(20.dp),
                        tint = if (t.state == Transfer.State.Failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(t.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                        val status = t.message ?: when (t.state) {
                            Transfer.State.Waiting -> "Waiting for the PC…"
                            Transfer.State.Running -> if (t.outgoing) "Sending…" else "Receiving…"
                            Transfer.State.Done -> if (t.outgoing) "Sent" else "Received"
                            Transfer.State.Failed -> "Didn't work"
                        }
                        Text(
                            if (t.uri != null) "$status · tap to open" else status,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (t.state == Transfer.State.Failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (t.state == Transfer.State.Running && t.total > 0) {
                            LinearProgressIndicator(progress = { t.progress }, Modifier.fillMaxWidth().padding(top = 3.dp))
                        }
                    }
                    if (t.state != Transfer.State.Running) {
                        IconButton(onClick = { onDismiss(t) }, Modifier.size(36.dp)) { Icon(PadIcons.Close, "Dismiss", Modifier.size(18.dp)) }
                    }
                }
            }
        }
    }
}

/** While the PC rings this phone. */
@Composable
fun RingDialog(onStop: () -> Unit) {
    AlertDialog(
        onDismissRequest = onStop,
        icon = { Icon(PadIcons.VolumeUp, null) },
        title = { Text("Your PC is ringing this phone") },
        text = { Text("Found it? Tap Stop.") },
        confirmButton = { TextButton(onClick = onStop) { Text("Stop") } },
    )
}
