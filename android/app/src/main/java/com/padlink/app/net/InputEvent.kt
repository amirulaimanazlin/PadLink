package com.padlink.app.net

import org.json.JSONArray
import org.json.JSONObject

/** Mouse input for the PC. See docs/PROTOCOL.md, "Step 3". */
sealed interface InputEvent {
    /** Relative pointer movement in PC pixels. */
    data class Move(val dx: Int, val dy: Int) : InputEvent
    /** Wheel units: 120 = one notch. Positive dy scrolls up, positive dx scrolls right. */
    data class Scroll(val dx: Int, val dy: Int) : InputEvent
    data class Click(val button: MouseButton) : InputEvent
    data class Button(val button: MouseButton, val down: Boolean) : InputEvent
    /** Text to type as-is ("\n" = Enter, "\t" = Tab). */
    data class Text(val text: String) : InputEvent
    /** One key press with modifiers held: a name like "enter"/"left"/"f5", or a single character. */
    data class Key(val key: String, val mods: Set<Modifier> = emptySet()) : InputEvent
    /** A media key (works with whatever app is playing on the PC). */
    data class Media(val action: MediaAction) : InputEvent
    /** Sets the PC's volume, 0–100. */
    data class VolumeSet(val level: Int) : InputEvent
    data class Power(val action: PowerAction) : InputEvent
}

enum class PowerAction(val wire: String, val label: String, val needsConfirm: Boolean) {
    Lock("lock", "Lock", false),
    Sleep("sleep", "Sleep", false),
    ScreenOff("screenoff", "Screen off", false),
    SignOut("signout", "Sign out", true),
    Restart("restart", "Restart", true),
    Shutdown("shutdown", "Shut down", true);

    companion object {
        fun fromWire(s: String) = entries.firstOrNull { it.wire == s }
    }
}

enum class MediaAction(val wire: String) {
    PlayPause("playpause"), Next("next"), Previous("previous"), Stop("stop"),
    VolumeUp("volumeup"), VolumeDown("volumedown"), Mute("mute"),
}

enum class Modifier(val wire: String, val label: String) {
    Ctrl("ctrl", "Ctrl"), Alt("alt", "Alt"), Shift("shift", "Shift"), Win("win", "Win")
}

enum class MouseButton(val wire: String) { Left("left"), Right("right"), Middle("middle") }

internal fun InputEvent.toJson(): JSONObject = when (this) {
    is InputEvent.Move -> JSONObject().put("type", "move").put("dx", dx).put("dy", dy)
    is InputEvent.Scroll -> JSONObject().put("type", "scroll").put("dx", dx).put("dy", dy)
    is InputEvent.Click -> JSONObject().put("type", "click").put("button", button.wire)
    is InputEvent.Button -> JSONObject().put("type", "button").put("button", button.wire).put("down", down)
    is InputEvent.Text -> JSONObject().put("type", "text").put("text", text)
    is InputEvent.Key -> JSONObject().put("type", "key").put("key", key).apply {
        if (mods.isNotEmpty()) put("mods", JSONArray(mods.sortedBy { it.ordinal }.map { it.wire }))
    }
    is InputEvent.Media -> JSONObject().put("type", "media").put("action", action.wire)
    is InputEvent.VolumeSet -> JSONObject().put("type", "volume_set").put("level", level.coerceIn(0, 100))
    is InputEvent.Power -> JSONObject().put("type", "power").put("action", action.wire)
}

/**
 * Merges back-to-back moves (and back-to-back scrolls) so a slow network sends fewer, bigger
 * steps instead of falling behind. Order relative to clicks and button presses is kept.
 */
internal fun coalesce(events: List<InputEvent>): List<InputEvent> {
    val out = ArrayList<InputEvent>(events.size)
    for (e in events) {
        val last = out.lastOrNull()
        when {
            e is InputEvent.Move && last is InputEvent.Move ->
                out[out.lastIndex] = InputEvent.Move(last.dx + e.dx, last.dy + e.dy)
            e is InputEvent.Scroll && last is InputEvent.Scroll ->
                out[out.lastIndex] = InputEvent.Scroll(last.dx + e.dx, last.dy + e.dy)
            // Dragging the volume slider: only the latest level matters.
            e is InputEvent.VolumeSet && last is InputEvent.VolumeSet -> out[out.lastIndex] = e
            e is InputEvent.Text && last is InputEvent.Text && last.text.length + e.text.length <= 1000 ->
                out[out.lastIndex] = InputEvent.Text(last.text + e.text)
            else -> out += e
        }
    }
    return out
}
