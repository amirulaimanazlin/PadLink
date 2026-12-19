package com.padlink.app.ui

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.padlink.app.MainViewModel
import com.padlink.app.discovery.PcDevice
import com.padlink.app.net.ConnectionState
import kotlinx.coroutines.delay

private val OnlineGreen = Color(0xFF22A05A)

@Composable
fun MainScreen(vm: MainViewModel) {
    val devices by vm.discovery.devices.collectAsStateWithLifecycle()
    val discoveryError by vm.discovery.error.collectAsStateWithLifecycle()
    val paired by vm.store.pairedIds.collectAsStateWithLifecycle()
    val state by vm.connection.state.collectAsStateWithLifecycle()
    var forgetTarget by remember { mutableStateOf<PcDevice?>(null) }
    val update by vm.updater.state.collectAsStateWithLifecycle()

    (state as? ConnectionState.Connected)?.let { connected ->
        ConnectedScreen(connected, vm)
        return
    }

    // Ticks once a second so "last seen 12s ago" stays current.
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1_000)
            now = SystemClock.elapsedRealtime()
        }
    }

    Surface(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(20.dp)
        ) {
            androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                androidx.compose.foundation.Image(
                    painter = androidx.compose.ui.res.painterResource(com.padlink.app.R.drawable.padlink_logo),
                    contentDescription = null,
                    modifier = Modifier.size(40.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp)),
                )
                Spacer(Modifier.width(12.dp))
                Text("PadLink", style = MaterialTheme.typography.headlineMedium)
            }
            val onlineCount = devices.count { it.online }
            Text(
                when {
                    onlineCount == 1 -> "1 PC online"
                    onlineCount > 1 -> "$onlineCount PCs online"
                    else -> "Looking for PCs on this Wi-Fi…"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            discoveryError?.let {
                Spacer(Modifier.height(12.dp))
                Text(it, color = MaterialTheme.colorScheme.error)
            }

            Spacer(Modifier.height(16.dp))
            UpdateBanner(update, vm::installUpdate, vm.updater::dismiss, Modifier.padding(bottom = 12.dp))
            ConnectionBanner(
                state = state,
                onCancel = vm::disconnect,
                onDisconnect = vm::disconnect,
                onDismiss = vm.connection::dismissError,
            )

            if (devices.isEmpty()) {
                EmptyState()
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(devices, key = { it.id }) { pc ->
                        PcCard(
                            device = pc,
                            now = now,
                            isPaired = pc.id in paired,
                            isConnected = (state as? ConnectionState.Connected)?.pc?.id == pc.id,
                            onClick = { vm.onPcTapped(pc) },
                            onForget = { forgetTarget = pc },
                        )
                    }
                }
            }
        }
    }

    (state as? ConnectionState.EnterCode)?.let { entry ->
        PairingCodeDialog(
            entry = entry,
            onSubmit = vm.connection::submitCode,
            onCancel = vm.connection::cancelPairing,
        )
    }

    forgetTarget?.let { pc ->
        AlertDialog(
            onDismissRequest = { forgetTarget = null },
            title = { Text("Forget ${pc.name}?") },
            text = { Text("You'll need to pair again (with a new code) to control this PC.") },
            confirmButton = {
                TextButton(onClick = { vm.forget(pc); forgetTarget = null }) { Text("Forget") }
            },
            dismissButton = { TextButton(onClick = { forgetTarget = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun ConnectionBanner(
    state: ConnectionState,
    onCancel: () -> Unit,
    onDisconnect: () -> Unit,
    onDismiss: () -> Unit,
) {
    when (state) {
        ConnectionState.Idle, is ConnectionState.EnterCode -> return

        is ConnectionState.Connecting -> BannerCard(MaterialTheme.colorScheme.secondaryContainer) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(12.dp))
                Text(
                    if (state.pairing) "Pairing with ${state.pc.name}…" else "Connecting to ${state.pc.name}…",
                    Modifier.weight(1f),
                )
                TextButton(onClick = onCancel) { Text("Cancel") }
            }
        }

        is ConnectionState.Connected -> BannerCard(MaterialTheme.colorScheme.primaryContainer) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Dot(OnlineGreen)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("Connected to ${state.pc.name}", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Encrypted" + (state.latencyMs?.let { " · $it ms" } ?: ""),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                OutlinedButton(onClick = onDisconnect) { Text("Disconnect") }
            }
        }

        is ConnectionState.Failed -> BannerCard(MaterialTheme.colorScheme.errorContainer) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(state.message, Modifier.weight(1f), color = MaterialTheme.colorScheme.onErrorContainer)
                TextButton(onClick = onDismiss) { Text("OK") }
            }
        }
    }
    Spacer(Modifier.height(16.dp))
}

@Composable
private fun BannerCard(color: Color, content: @Composable () -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = color),
    ) {
        Column(Modifier.padding(16.dp)) { content() }
    }
}

@Composable
private fun PcCard(
    device: PcDevice,
    now: Long,
    isPaired: Boolean,
    isConnected: Boolean,
    onClick: () -> Unit,
    onForget: () -> Unit,
) {
    Card(
        Modifier
            .fillMaxWidth()
            // Offline PCs stay tappable: some routers block the broadcasts but not direct connections.
            .clickable(enabled = !isConnected, onClick = onClick)
    ) {
        Row(Modifier.padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Dot(if (device.online) OnlineGreen else Color.Gray)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(device.name, style = MaterialTheme.typography.titleMedium)
                val status = when {
                    !device.online -> "Offline · last seen ${formatAgo(now - device.lastSeenMs)}"
                    isConnected -> "Connected · ${device.address}"
                    isPaired -> "Paired · tap to connect"
                    else -> "Tap to pair · ${device.address}"
                }
                Text(
                    status,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (isPaired) {
                TextButton(onClick = onForget) { Text("Forget") }
            }
        }
    }
}

@Composable
private fun PairingCodeDialog(
    entry: ConnectionState.EnterCode,
    onSubmit: (String) -> Unit,
    onCancel: () -> Unit,
) {
    // Keyed on the state so the field clears after a wrong attempt.
    var code by remember(entry) { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(entry) { focus.requestFocus() }

    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text("Pair with ${entry.pc.name}") },
        text = {
            Column {
                Text("Enter the 6-digit code shown on your PC.")
                Spacer(Modifier.height(16.dp))
                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it.filter(Char::isDigit).take(6) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focus),
                    singleLine = true,
                    isError = entry.lastWasWrong,
                    textStyle = MaterialTheme.typography.headlineSmall.copy(
                        letterSpacing = 8.sp,
                        textAlign = TextAlign.Center,
                    ),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (code.length == 6) onSubmit(code) }),
                    supportingText = if (entry.lastWasWrong) {
                        {
                            val tries = if (entry.attemptsLeft == 1) "1 try" else "${entry.attemptsLeft} tries"
                            Text("That code doesn't match. $tries left.")
                        }
                    } else null,
                )
            }
        },
        confirmButton = {
            Button(enabled = code.length == 6, onClick = { onSubmit(code) }) { Text("Pair") }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel") } },
    )
}

@Composable
private fun Dot(color: Color) {
    Spacer(
        Modifier
            .size(12.dp)
            .clip(CircleShape)
            .background(color)
    )
}

@Composable
private fun EmptyState() {
    Column(Modifier.fillMaxWidth().padding(top = 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        CircularProgressIndicator()
        Spacer(Modifier.height(20.dp))
        Text(
            "Start PadLink on your PC and make sure both devices are on the same Wi-Fi.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

private fun formatAgo(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return when {
        s < 60 -> "${s}s ago"
        s < 3600 -> "${s / 60} min ago"
        else -> "${s / 3600} h ago"
    }
}
