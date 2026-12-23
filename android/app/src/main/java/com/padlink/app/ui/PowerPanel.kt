package com.padlink.app.ui

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.padlink.app.net.InputEvent
import com.padlink.app.net.PcStatus
import com.padlink.app.net.PowerAction
import kotlinx.coroutines.delay

private fun PowerAction.icon(): ImageVector = when (this) {
    PowerAction.Lock -> PadIcons.Lock
    PowerAction.Sleep -> PadIcons.Sleep
    PowerAction.ScreenOff -> PadIcons.Monitor
    PowerAction.SignOut -> PadIcons.Logout
    PowerAction.Restart -> PadIcons.Restart
    PowerAction.Shutdown -> PadIcons.Power
}

private fun PowerAction.description(): String = when (this) {
    PowerAction.Lock -> "Locks the PC. You'll need your PIN or password to get back in."
    PowerAction.Sleep -> "Puts the PC to sleep. PadLink disconnects until it wakes."
    PowerAction.ScreenOff -> "Turns the monitor off. Move the pointer to wake it."
    PowerAction.SignOut -> "Signs you out of Windows. Open apps are closed, and unsaved work is lost."
    PowerAction.Restart -> "Restarts the PC straight away. Open apps are closed, and unsaved work is lost."
    PowerAction.Shutdown -> "Shuts the PC down straight away. Open apps are closed, and unsaved work is lost."
}

/** Lock, sleep, screen off, sign out, restart, shut down. */
@Composable
fun ColumnScope.PowerPanel(
    pcName: String,
    status: PcStatus,
    send: (InputEvent) -> Unit,
    onDismissNotice: () -> Unit,
) {
    var confirm by remember { mutableStateOf<PowerAction?>(null) }

    Spacer(Modifier.height(16.dp))
    status.notice?.let { notice ->
        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(notice, Modifier.weight(1f), color = MaterialTheme.colorScheme.onErrorContainer)
                TextButton(onClick = onDismissNotice) { Text("OK") }
            }
        }
        Spacer(Modifier.height(16.dp))
    }

    val rows = PowerAction.entries.chunked(2)
    rows.forEach { pair ->
        Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            pair.forEach { action ->
                PowerTile(action, Modifier.weight(1f)) {
                    // Lock / sleep / screen off are easy to undo; the rest ask first.
                    if (action.needsConfirm) confirm = action else send(InputEvent.Power(action))
                }
            }
        }
        Spacer(Modifier.height(12.dp))
    }
    Text(
        "Sign out, restart and shut down ask you to confirm first.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    confirm?.let { action ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            icon = { Icon(action.icon(), null) },
            title = { Text("${action.label} $pcName?") },
            text = {
                Text(
                    action.description()
                )
            },
            confirmButton = {
                Button(
                    onClick = { send(InputEvent.Power(action)); confirm = null },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                ) { Text(action.label) }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun PowerTile(action: PowerAction, modifier: Modifier, onClick: () -> Unit) {
    FilledTonalButton(
        onClick = onClick,
        modifier = modifier.fillMaxSize(),
        shape = RoundedCornerShape(20.dp),
        colors = if (action.needsConfirm) {
            ButtonDefaults.filledTonalButtonColors(
                containerColor = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer,
            )
        } else ButtonDefaults.filledTonalButtonColors(),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(action.icon(), null, Modifier.size(36.dp))
            Spacer(Modifier.height(8.dp))
            Text(action.label, style = MaterialTheme.typography.titleMedium)
        }
    }
}
