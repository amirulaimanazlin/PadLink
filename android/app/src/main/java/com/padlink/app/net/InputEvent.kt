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
    /** Shuts the PC down in [minutes] (replaces a running timer); 0 cancels it. */
    data class ShutdownTimer(val minutes: Int) : InputEvent
    /** Asks the PC for its open windows (it answers with `windows`). */
    data object WindowsList : InputEvent
    data class WindowAction(val id: Long, val action: WindowCommand) : InputEvent
    /** Opens an http(s) address in the PC's default browser. */
    data class OpenUrl(val url: String) : InputEvent
    /** One piece of clipboard content for the PC; [paste] = press Ctrl+V once it's all there. */
    data class ClipPart(val id: Long, val kind: ClipKind, val index: Int, val count: Int, val data: String, val paste: Boolean) : InputEvent
    /** Asks for the PC's clipboard (answered with `clip_part`s or `clip_empty`). */
    data object ClipGet : InputEvent
    /** Makes a PC speaker / microphone the default one (an id from `audio_devices`). */
    data class AudioDeviceSet(val id: String) : InputEvent
    /** Controls one player on the PC (not just the one Windows thinks is current). */
    data class MediaControl(val player: String, val action: MediaAction) : InputEvent
    data class MediaSeek(val player: String, val positionMs: Long) : InputEvent
    /** What the PC does when this phone leaves (`action`: none, lock, sleep, shutdown). */
    data class AwayAction(val action: String) : InputEvent

    /** Shared text: a link opens on the PC, anything else goes on its clipboard. */
    data class ShareText(val text: String) : InputEvent

    /** Discord on the PC (`action`: mute, deafen, leave, join + `channel`, open). */
    data class Discord(val action: String, val channel: String = "") : InputEvent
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

enum class WindowCommand(val wire: String) { Focus("focus"), Minimize("minimize"), Close("close") }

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
    is InputEvent.ShutdownTimer -> JSONObject().put("type", "shutdown_timer").put("minutes", minutes)
    InputEvent.WindowsList -> JSONObject().put("type", "windows_list")
    is InputEvent.WindowAction -> JSONObject().put("type", "window_action").put("id", id).put("action", action.wire)
    is InputEvent.OpenUrl -> JSONObject().put("type", "open_url").put("url", url)
    is InputEvent.ClipPart -> JSONObject().put("type", "clip_part").put("id", id).put("kind", kind.wire)
        .put("index", index).put("count", count).put("data", data).put("paste", paste)
    InputEvent.ClipGet -> JSONObject().put("type", "clip_get")
    is InputEvent.AudioDeviceSet -> JSONObject().put("type", "audio_device_set").put("id", id)
    is InputEvent.MediaControl -> JSONObject().put("type", "media_control").put("player", player).put("action", action.wire)
    is InputEvent.MediaSeek -> JSONObject().put("type", "media_seek").put("player", player).put("positionMs", positionMs)
    is InputEvent.AwayAction -> JSONObject().put("type", "away_action").put("action", action)
    is InputEvent.ShareText -> JSONObject().put("type", "share_text").put("text", text)
    is InputEvent.Discord -> JSONObject().put("type", "discord").put("action", action).apply { if (channel.isNotEmpty()) put("channel", channel) }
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
