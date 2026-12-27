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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.padlink.app.net.InputEvent
import com.padlink.app.net.PcStatus
import com.padlink.app.net.PowerAction
import com.padlink.app.net.ShutdownTimer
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
    status.shutdownTimer?.let { ShutdownTimerCard(it, send) }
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

/** "1:05:09" or "29:41". */
internal fun timeLeft(ms: Long): String {
    val s = (ms.coerceAtLeast(0) + 999) / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

private const val MAX_TIMER_MINUTES = 24 * 60

/** Total minutes from the two boxes (empty counts as 0), or null if it isn't 1 minute to 24 hours. */
internal fun timerMinutes(hours: String, minutes: String): Int? {
    val h = if (hours.isEmpty()) 0 else hours.toIntOrNull() ?: return null
    val m = if (minutes.isEmpty()) 0 else minutes.toIntOrNull() ?: return null
    return (h * 60 + m).takeIf { it in 1..MAX_TIMER_MINUTES }
}

/** The time of day [minutes] from now, in the phone's 12 or 24 hour format. */
private fun clockIn(context: android.content.Context, minutes: Int): String =
    android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(System.currentTimeMillis() + minutes * 60_000L))

@Composable
private fun NumberBox(label: String, value: String, isError: Boolean, modifier: Modifier, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = { new -> onChange(new.filter(Char::isDigit).take(2)) },
        label = { Text(label) },
        singleLine = true,
        isError = isError,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = modifier,
    )
}

/** Sets a shutdown timer, or shows the running one. The PC keeps the time, so the phone can leave. */
@Composable
private fun ShutdownTimerCard(timer: ShutdownTimer, send: (InputEvent) -> Unit) {
    var choosing by remember { mutableStateOf(false) }
    val endsAt = timer.endsAt
    if (endsAt == null) {
        FilledTonalButton(onClick = { choosing = true }, modifier = Modifier.fillMaxWidth()) {
            Icon(PadIcons.Power, null, Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text("Shut down timer")
        }
    } else {
        var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
        LaunchedEffect(endsAt) {
            while (true) {
                now = SystemClock.elapsedRealtime()
                delay(500)
            }
        }
        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
            Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Shutting down in", style = MaterialTheme.typography.bodySmall)
                    Text(timeLeft(endsAt - now), style = MaterialTheme.typography.titleLarge)
                }
                TextButton(onClick = { choosing = true }) { Text("Change") }
                Button(onClick = { send(InputEvent.ShutdownTimer(0)) }) { Text("Cancel") }
            }
        }
    }
    Spacer(Modifier.height(8.dp))

    if (choosing) {
        var hoursText by remember { mutableStateOf("0") }
        var minutesText by remember { mutableStateOf("30") }
        val minutes = timerMinutes(hoursText, minutesText)
        AlertDialog(
            onDismissRequest = { choosing = false },
            title = { Text("Shut down in") },
            text = {
                Column {
                    listOf(listOf(15 to "15 min", 30 to "30 min", 45 to "45 min"), listOf(60 to "1 hour", 90 to "1½ h", 120 to "2 hours")).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            row.forEach { (value, label) ->
                                FilterChip(selected = minutes == value, onClick = { hoursText = "${value / 60}"; minutesText = "${value % 60}" }, label = { Text(label, maxLines = 1) })
                            }
                        }
                    }
                    Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        NumberBox("Hours", hoursText, minutes == null, Modifier.weight(1f)) { hoursText = it }
                        NumberBox("Minutes", minutesText, minutes == null, Modifier.weight(1f)) { minutesText = it }
                    }
                    Text(
                        if (minutes == null) "Pick between 1 minute and 24 hours."
                        else "Shuts down at ${clockIn(LocalContext.current, minutes)}.",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                    Text(
                        "Keeps going if your phone disconnects. The PC shows a countdown for the last minute, then closes open apps: unsaved work is lost.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            },
            confirmButton = {
                Button(enabled = minutes != null, onClick = { minutes?.let { send(InputEvent.ShutdownTimer(it)) }; choosing = false }) { Text("Start") }
            },
            dismissButton = { TextButton(onClick = { choosing = false }) { Text("Back") } },
        )
    }
}
