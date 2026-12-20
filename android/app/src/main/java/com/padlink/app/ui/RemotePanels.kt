package com.padlink.app.ui

import android.os.SystemClock
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.padlink.app.net.InputEvent
import com.padlink.app.net.MediaAction
import com.padlink.app.net.Modifier as KeyMod
import com.padlink.app.net.PcStatus
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

// ---------------------------------------------------------------- slides

/** A presentation clicker for PowerPoint, Google Slides, Keynote-style apps and PDFs. */
@Composable
fun ColumnScope.SlidesPanel(send: (InputEvent) -> Unit) {
    fun key(name: String, vararg mods: KeyMod) = send(InputEvent.Key(name, mods.toSet()))

    // Talk timer: starts when the slideshow starts; tap it to reset.
    var startedAt by rememberSaveable { mutableLongStateOf(0L) }
    var now by rememberSaveable { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(startedAt) {
        while (startedAt != 0L) {
            now = SystemClock.elapsedRealtime()
            delay(500)
        }
    }
    fun start() {
        if (startedAt == 0L) startedAt = SystemClock.elapsedRealtime()
    }

    Spacer(Modifier.height(12.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SmallKey("Start", Modifier.weight(1f)) { key("f5"); start() }
        SmallKey("From here", Modifier.weight(1f)) { key("f5", KeyMod.Shift); start() }
        SmallKey("Black", Modifier.weight(1f)) { key("b") }
        SmallKey("End", Modifier.weight(1f)) { key("escape"); startedAt = 0L }
    }

    Spacer(Modifier.height(12.dp))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            if (startedAt == 0L) "Timer starts with the slideshow" else formatElapsed(now - startedAt),
            Modifier
                .weight(1f)
                .clickable { startedAt = 0L },
            style = if (startedAt == 0L) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            "Volume buttons:\nup = next, down = back",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.End,
        )
    }

    Spacer(Modifier.height(12.dp))
    BigKey("Next", PadIcons.ChevronRight, Modifier.weight(1f), primary = true) { key("pagedown") }
    Spacer(Modifier.height(12.dp))
    BigKey("Back", PadIcons.ChevronLeft, Modifier.height(110.dp), primary = false) { key("pageup") }
}

@Composable
private fun SmallKey(label: String, modifier: Modifier, onClick: () -> Unit) {
    FilledTonalButton(onClick = onClick, modifier = modifier, contentPadding = androidx.compose.foundation.layout.PaddingValues(4.dp)) {
        Text(label, maxLines = 1)
    }
}

@Composable
private fun BigKey(label: String, icon: ImageVector, modifier: Modifier, primary: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(24.dp)
    val content: @Composable () -> Unit = {
        Icon(icon, null, Modifier.size(40.dp))
        Spacer(Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.headlineSmall)
    }
    if (primary) {
        Button(onClick = onClick, modifier = modifier.fillMaxWidth(), shape = shape) { content() }
    } else {
        FilledTonalButton(onClick = onClick, modifier = modifier.fillMaxWidth(), shape = shape) { content() }
    }
}

private fun formatElapsed(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}
