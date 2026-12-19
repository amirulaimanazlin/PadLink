package com.padlink.app.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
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

private val SpecialKeys = listOf(
    "Esc" to "escape", "Tab" to "tab", "←" to "left", "↑" to "up", "↓" to "down", "→" to "right",
    "Enter" to "enter", "⌫" to "backspace", "Del" to "delete", "Home" to "home", "End" to "end",
    "PgUp" to "pageup", "PgDn" to "pagedown", "Ins" to "insert", "Start" to "win", "PrtSc" to "printscreen",
) + (1..12).map { "F$it" to "f$it" }

/** Common shortcuts: label, key, modifiers. */
private val Shortcuts = listOf(
    Triple("Copy", "c", setOf(KeyMod.Ctrl)),
    Triple("Paste", "v", setOf(KeyMod.Ctrl)),
    Triple("Cut", "x", setOf(KeyMod.Ctrl)),
    Triple("Undo", "z", setOf(KeyMod.Ctrl)),
    Triple("Select all", "a", setOf(KeyMod.Ctrl)),
    Triple("Switch app", "tab", setOf(KeyMod.Alt)),
    Triple("Task view", "tab", setOf(KeyMod.Win)),
    Triple("Desktop", "d", setOf(KeyMod.Win)),
    Triple("Close", "f4", setOf(KeyMod.Alt)),
)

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
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(vertical = 6.dp)
            .semantics { contentDescription = "Special keys" },
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        KeyMod.entries.forEach { m ->
            FilterChip(selected = m in modifiers.held, onClick = { modifiers.toggle(m) }, label = { Text(m.label) })
        }
        SpecialKeys.forEach { (label, key) ->
            OutlinedButton(
                onClick = { tracker.key(InputEvent.Key(key)) },
                contentPadding = PaddingValues(horizontal = 12.dp),
            ) { Text(label) }
        }
        VerticalDivider(Modifier.height(32.dp))
        Shortcuts.forEach { (label, key, m) ->
            FilledTonalButton(
                onClick = { tracker.key(InputEvent.Key(key, m)) },
                contentPadding = PaddingValues(horizontal = 12.dp),
            ) { Text(label) }
        }
    }
}
