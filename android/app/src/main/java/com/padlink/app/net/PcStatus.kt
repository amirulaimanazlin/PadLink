package com.padlink.app.net

import org.json.JSONObject

/** What the PC reports back while connected (step 5+). */
data class PcStatus(
    /** Speaker volume 0–100, or null if the PC has no output device (or hasn't said yet). */
    val volume: Int? = null,
    val muted: Boolean = false,
    val nowPlaying: NowPlaying? = null,
    /** A one-off message for the user (e.g. power controls are turned off on the PC). */
    val notice: String? = null,
    /** The window in front on the PC. */
    val activeWindow: ActiveWindow? = null,
)

/** [iconPng] is the app's icon as PNG bytes, or null. */
class ActiveWindow(val title: String, val app: String, val iconPng: ByteArray?) {
    override fun equals(other: Any?) =
        other is ActiveWindow && title == other.title && app == other.app && iconPng.contentEquals(other.iconPng)
    override fun hashCode() = title.hashCode() * 31 + app.hashCode()
}

data class NowPlaying(val title: String, val artist: String, val app: String, val playing: Boolean)

/** Applies a PC → phone status message; returns null if [message] isn't one. [nowMs] = elapsedRealtime. */
internal fun PcStatus.apply(message: JSONObject, nowMs: Long = 0L): PcStatus? = when (message.optString("type")) {
    "volume" ->
        if (message.optBoolean("available")) copy(volume = message.optInt("level").coerceIn(0, 100), muted = message.optBoolean("muted"))
        else copy(volume = null, muted = false)
    "now_playing" -> copy(
        nowPlaying = NowPlaying(
            title = message.optString("title").take(200),
            artist = message.optString("artist").take(200),
            app = message.optString("app").take(60),
            playing = message.optBoolean("playing"),
        ).takeIf { it.title.isNotBlank() || it.playing }
    )
    "active_window" -> copy(
        activeWindow = ActiveWindow(
            title = message.optString("title").take(200),
            app = message.optString("app").take(80),
            iconPng = message.optString("icon").takeIf { it.isNotEmpty() && it.length < 64_000 }
                ?.let { runCatching { java.util.Base64.getDecoder().decode(it) }.getOrNull() },
        ).takeIf { it.title.isNotBlank() }
    )
    "power_refused" -> copy(notice = "Power controls are turned off on the PC. Turn them on from PadLink's tray icon menu.")
    else -> null
}
