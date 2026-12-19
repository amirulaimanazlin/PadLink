package com.padlink.app.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.padlink.app.net.InputEvent
import com.padlink.app.net.Modifier as KeyMod
import com.padlink.app.net.PcStatus
import com.padlink.app.net.PcWindow
import com.padlink.app.net.WindowCommand
import com.padlink.app.net.webAddressFor
import kotlinx.coroutines.delay

/** App switcher (the PC's open windows) and browser remote. */
@Composable
fun ColumnScope.AppsPanel(status: PcStatus, send: (InputEvent) -> Unit) {
    var browser by rememberSaveable { mutableStateOf(false) }
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 12.dp)) {
        SegmentedButton(
            selected = !browser,
            onClick = { browser = false },
            shape = SegmentedButtonDefaults.itemShape(0, 2),
            icon = {},
        ) { Text("Open apps") }
        SegmentedButton(
            selected = browser,
            onClick = { browser = true },
            shape = SegmentedButtonDefaults.itemShape(1, 2),
            icon = {},
        ) { Text("Browser") }
    }
    Spacer(Modifier.height(12.dp))
    if (browser) BrowserRemote(send) else OpenApps(status, send)
}

@Composable
private fun ColumnScope.OpenApps(status: PcStatus, send: (InputEvent) -> Unit) {
    val currentSend by rememberUpdatedState(send)
    // Keep the list fresh while it's on screen.
    LaunchedEffect(Unit) {
        while (true) {
            currentSend(InputEvent.WindowsList)
            delay(2_000)
        }
    }
    // A stable order (by app, then title): the PC's front-to-back order changes every time a
    // window is brought forward, which would move rows under your finger.
    val windows = remember(status.windows) {
        status.windows?.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER, PcWindow::app).thenBy(String.CASE_INSENSITIVE_ORDER, PcWindow::title).thenBy(PcWindow::id))
    }
    when {
        windows == null -> Hint("Loading the PC's windows…")
        windows.isEmpty() -> Hint("No open windows on the PC.")
        else -> LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(windows, key = { it.id }) { w ->
                WindowRow(
                    w,
                    status.appIcons[w.iconKey],
                    onFocus = { send(InputEvent.WindowAction(w.id, WindowCommand.Focus)) },
                    onMinimize = { send(InputEvent.WindowAction(w.id, WindowCommand.Minimize)) },
                    onClose = { send(InputEvent.WindowAction(w.id, WindowCommand.Close)) },
                )
            }
        }
    }
}

@Composable
private fun ColumnScope.Hint(text: String) {
    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
        Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun WindowRow(
    w: PcWindow,
    iconPng: ByteArray?,
    onFocus: () -> Unit,
    onMinimize: () -> Unit,
    onClose: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Card(
        Modifier.fillMaxWidth().clickable(onClick = onFocus),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = if (w.active) colors.primaryContainer else colors.surfaceVariant),
    ) {
        Row(Modifier.padding(start = 14.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            val icon = remember(iconPng) {
                iconPng?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }.getOrNull() }
            }
            if (icon != null) Image(icon, null, Modifier.size(28.dp))
            else Icon(PadIcons.Monitor, null, Modifier.size(28.dp), tint = colors.onSurfaceVariant)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(w.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    buildString {
                        append(w.app)
                        if (w.active) append(" · in front")
                        if (w.minimized) append(" · minimised")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = onMinimize) { Icon(PadIcons.Minimize, "Minimise ${w.title}") }
            IconButton(onClick = onClose) { Icon(PadIcons.Close, "Close ${w.title}") }
        }
    }
}

/** Browser shortcut: label, icon (optional), key, modifiers. Work in Chrome, Edge and Firefox. */
private class WebKey(val label: String, val icon: ImageVector?, val key: String, val mods: Set<KeyMod> = emptySet())

private val WebKeyRows = listOf(
    listOf(
        WebKey("Back", PadIcons.ArrowBack, "left", setOf(KeyMod.Alt)),
        WebKey("Forward", PadIcons.ArrowForward, "right", setOf(KeyMod.Alt)),
        WebKey("Reload", PadIcons.Refresh, "f5"),
    ),
    listOf(
        WebKey("New tab", null, "t", setOf(KeyMod.Ctrl)),
        WebKey("Close tab", null, "w", setOf(KeyMod.Ctrl)),
        WebKey("Reopen tab", null, "t", setOf(KeyMod.Ctrl, KeyMod.Shift)),
    ),
    listOf(
        WebKey("‹ Tab", null, "tab", setOf(KeyMod.Ctrl, KeyMod.Shift)),
        WebKey("Tab ›", null, "tab", setOf(KeyMod.Ctrl)),
        WebKey("Address bar", null, "l", setOf(KeyMod.Ctrl)),
    ),
    listOf(
        WebKey("Zoom −", null, "-", setOf(KeyMod.Ctrl)),
        WebKey("Zoom 100%", null, "0", setOf(KeyMod.Ctrl)),
        WebKey("Zoom +", null, "=", setOf(KeyMod.Ctrl)),
    ),
    listOf(
        WebKey("Top", null, "home"),
        WebKey("Page up", null, "pageup"),
        WebKey("Page down", null, "pagedown"),
    ),
    listOf(
        WebKey("Find", null, "f", setOf(KeyMod.Ctrl)),
        WebKey("Full screen", null, "f11"),
        WebKey("Bottom", null, "end"),
    ),
)

@Composable
private fun ColumnScope.BrowserRemote(send: (InputEvent) -> Unit) {
    var typed by rememberSaveable { mutableStateOf("") }
    val focus = LocalFocusManager.current
    val go = {
        webAddressFor(typed)?.let {
            send(InputEvent.OpenUrl(it))
            typed = ""
            focus.clearFocus()
        }
    }
    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = typed,
                onValueChange = { typed = it.take(2000) },
                modifier = Modifier.weight(1f),
                singleLine = true,
                placeholder = { Text("Address or search") },
                leadingIcon = { Icon(PadIcons.Globe, null) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { go() }),
            )
            Spacer(Modifier.width(8.dp))
            Button(onClick = { go() }, enabled = typed.isNotBlank()) { Text("Open") }
        }
        Text(
            "Opens in a new tab of the PC's default browser.",
            Modifier.padding(top = 4.dp, bottom = 12.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        WebKeyRows.forEach { row ->
            Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { k ->
                    FilledTonalButton(
                        onClick = { send(InputEvent.Key(k.key, k.mods)) },
                        modifier = Modifier.weight(1f).height(56.dp),
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(horizontal = 6.dp),
                    ) {
                        if (k.icon != null) {
                            Icon(k.icon, null, Modifier.size(20.dp))
                            Spacer(Modifier.width(4.dp))
                        }
                        Text(k.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}
