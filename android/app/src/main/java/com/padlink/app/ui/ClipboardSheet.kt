package com.padlink.app.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.padlink.app.input.PhoneClipboard
import com.padlink.app.net.Clip
import com.padlink.app.net.InputEvent
import com.padlink.app.net.clipParts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Clipboard sync, both ways, only when asked: send the phone's clipboard to the PC (optionally
 * pasting it there), or fetch the PC's clipboard onto the phone.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClipboardSheet(
    lastFromPc: Clip?,
    message: String?,
    onMessage: (String) -> Unit,
    send: (InputEvent) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    fun sendPhoneClipboard(paste: Boolean) {
        scope.launch {
            // Reading (and shrinking) an image can take a moment; keep it off the UI thread.
            val clip = withContext(Dispatchers.IO) { runCatching { PhoneClipboard.read(context) }.getOrNull() }
            if (clip == null) {
                onMessage("The phone's clipboard is empty (or holds something other than text or a picture).")
                return@launch
            }
            val parts = withContext(Dispatchers.Default) { clipParts(System.currentTimeMillis(), clip, paste) }
            parts.forEach(send)
            onMessage(if (clip is Clip.Image) "Sending picture…" else "Sending text…")
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Clipboard", style = MaterialTheme.typography.titleLarge)
            Text(
                "Text and pictures, only when you tap: nothing is shared automatically.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { sendPhoneClipboard(paste = false) }, Modifier.weight(1f)) { Text("Copy to PC") }
                FilledTonalButton(onClick = { sendPhoneClipboard(paste = true) }, Modifier.weight(1f)) { Text("Paste on PC") }
            }
            OutlinedButton(onClick = { send(InputEvent.ClipGet); onMessage("Asking the PC…") }, Modifier.fillMaxWidth()) {
                Text("Get the PC's clipboard")
            }
            message?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
            lastFromPc?.let { ClipPreview(it) }
        }
    }
}

@Composable
private fun ClipPreview(clip: Clip) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Text("Last from the PC (now on this phone's clipboard)", style = MaterialTheme.typography.labelMedium)
            when (clip) {
                is Clip.Text -> Text(
                    clip.text,
                    Modifier.padding(top = 6.dp),
                    maxLines = 6,
                    overflow = TextOverflow.Ellipsis,
                )
                is Clip.Image -> {
                    val bitmap = remember(clip) {
                        runCatching { BitmapFactory.decodeByteArray(clip.png, 0, clip.png.size)?.asImageBitmap() }.getOrNull()
                    }
                    if (bitmap != null) {
                        Image(
                            bitmap, "Picture from the PC",
                            Modifier.padding(top = 6.dp).fillMaxWidth().heightIn(max = 220.dp),
                            contentScale = ContentScale.Fit,
                        )
                    }
                }
            }
        }
    }
}
