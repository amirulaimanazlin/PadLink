package com.padlink.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.padlink.app.input.ImeTextTracker
import com.padlink.app.input.KeyCaptureView
import com.padlink.app.net.InputEvent
import com.padlink.app.net.Modifier as KeyMod

/**
 * Ctrl/Alt/Shift/Win as tapped on the Ctrl bar: they apply to the next key or letter
 * (from the phone keyboard, the Fn bar or the Ctrl bar), then switch off.
 */
@Stable
class StickyModifiers {
    var held by mutableStateOf(emptySet<KeyMod>())
        private set
    internal var view: KeyCaptureView? = null

    fun toggle(m: KeyMod) {
        held = if (m in held) held - m else held + m
        view?.resetIme()
    }

    /** Applies (and then clears) the held modifiers to [e]: "c" with Ctrl held becomes Ctrl+C. */
    fun apply(e: InputEvent): InputEvent {
        val mods = held
        if (mods.isEmpty()) return e
        val single = (e as? InputEvent.Text)?.text?.takeIf { it.codePointCount(0, it.length) == 1 }
        val out = when {
            single != null -> InputEvent.Key(single.lowercase(), mods)
            e is InputEvent.Key -> e.copy(mods = e.mods + mods)
            else -> return e
        }
        held = emptySet()
        // The keyboard thinks it typed "c"; make it forget so the next letter starts fresh.
        view?.post { view?.resetIme() }
        return out
    }
}

/**
 * Sends the phone keyboard's typing to the PC. [open] shows or hides the on-screen keyboard;
 * while it's open, a bar above it has the keys phones don't: Ctrl/Alt/Shift/Win (apply to the next
 * key, then switch off), Esc, Tab, arrows, F1–F12 and so on, plus common shortcuts.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun KeyboardInput(
    open: Boolean,
    onClosed: () -> Unit,
    onEvent: (InputEvent) -> Unit,
) {
    val modifiers = remember { StickyModifiers() }
    val currentOnEvent by rememberUpdatedState(onEvent)
    var view by remember { mutableStateOf<KeyCaptureView?>(null) }
    val tracker = remember { ImeTextTracker { e -> currentOnEvent(modifiers.apply(e)) } }

    // 1-dp view that owns the keyboard connection.
    AndroidView(
        factory = { KeyCaptureView(it, tracker).also { v -> view = v; modifiers.view = v } },
        modifier = Modifier.size(1.dp),
    )

    LaunchedEffect(open, view) {
        val v = view ?: return@LaunchedEffect
        if (open) v.showKeyboard() else v.hideKeyboard()
    }

    // The keyboard can also be closed with the phone's Back gesture.
    val imeVisible = WindowInsets.isImeVisible
    var seenVisible by remember { mutableStateOf(false) }
    LaunchedEffect(imeVisible, open) {
        if (!open) seenVisible = false
        else if (imeVisible) seenVisible = true
        else if (seenVisible) {
            seenVisible = false
            onClosed()
        }
    }

    if (!open) return
    var group by rememberSaveable { mutableStateOf(KeyGroup.Keys) }
    Column(
        Modifier
            .fillMaxWidth()
            .padding(top = 6.dp, bottom = 4.dp)
            .semantics { contentDescription = "Special keys" },
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // Ctrl / Alt / Shift / Win on top; the key groups sit right above the phone keyboard.
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            KeyMod.entries.forEach { m ->
                FilterChip(
                    selected = m in modifiers.held,
                    onClick = { modifiers.toggle(m) },
                    label = { Text(m.label, Modifier.fillMaxWidth(), textAlign = TextAlign.Center) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
        val press: (String, Set<KeyMod>) -> Unit = { key, mods -> tracker.key(InputEvent.Key(key, mods)) }
        when (group) {
            KeyGroup.Keys -> KeyGrid(EditKeys, columns = 6, press)
            KeyGroup.Arrows -> KeyGrid(ArrowKeys, columns = 4, press)
            KeyGroup.FKeys -> KeyGrid(FunctionKeys, columns = 6, press)
            KeyGroup.Shortcuts -> KeyGrid(Shortcuts, columns = 5, press)
        }
        // One group at a time, so every key is in view without scrolling sideways.
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            KeyGroup.entries.forEach { g ->
                FilterChip(
                    selected = g == group,
                    onClick = { group = g },
                    label = { Text(g.label, Modifier.fillMaxWidth(), style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center, maxLines = 1, softWrap = false) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

private enum class KeyGroup(val label: String) { Keys("Keys"), Arrows("Arrows"), FKeys("F1–F12"), Shortcuts("Shortcuts") }

/** A key on the special-keys bar: label, key name, modifiers. A null entry leaves a gap. */
private typealias PadKey = Triple<String, String, Set<KeyMod>>

private fun key(label: String, key: String, vararg mods: KeyMod): PadKey = Triple(label, key, mods.toSet())

private val EditKeys = listOf(
    key("Esc", "escape"), key("Tab", "tab"), key("Enter", "enter"), key("⌫", "backspace"), key("Del", "delete"), key("Ins", "insert"),
    key("Home", "home"), key("End", "end"), key("PgUp", "pageup"), key("PgDn", "pagedown"), key("Start", "win"), key("PrtSc", "printscreen"),
)

// Laid out like a keyboard's arrow block.
private val ArrowKeys = listOf(
    key("Home", "home"), key("↑", "up"), key("End", "end"), key("PgUp", "pageup"),
    key("←", "left"), key("↓", "down"), key("→", "right"), key("PgDn", "pagedown"),
)

private val FunctionKeys = (1..12).map { key("F$it", "f$it") }

private val Shortcuts = listOf(
    key("Copy", "c", KeyMod.Ctrl), key("Paste", "v", KeyMod.Ctrl), key("Cut", "x", KeyMod.Ctrl),
    key("Undo", "z", KeyMod.Ctrl), key("Save", "s", KeyMod.Ctrl),
    key("Select all", "a", KeyMod.Ctrl), key("Switch app", "tab", KeyMod.Alt), key("Task view", "tab", KeyMod.Win),
    key("Desktop", "d", KeyMod.Win), key("Close", "f4", KeyMod.Alt),
)

@Composable
private fun KeyGrid(keys: List<PadKey>, columns: Int, press: (String, Set<KeyMod>) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        keys.chunked(columns).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { (label, k, mods) ->
                    Surface(
                        onClick = { press(k, mods) },
                        modifier = Modifier.weight(1f).height(42.dp),
                        shape = RoundedCornerShape(10.dp),
                        color = if (mods.isEmpty()) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.secondaryContainer,
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                label,
                                style = when {
                                    label.length == 1 -> MaterialTheme.typography.titleLarge
                                    label.length > 6 -> MaterialTheme.typography.labelSmall
                                    else -> MaterialTheme.typography.labelLarge
                                },
                                maxLines = 1,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
                // Keep a short last row's keys the same size as the rest.
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}
