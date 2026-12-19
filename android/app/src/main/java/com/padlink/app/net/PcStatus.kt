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
    /** The PC's open windows, front to back (null until asked for). */
    val windows: List<PcWindow>? = null,
    /** App icons (PNG bytes) by the key `windows` refers to; sent once per app. */
    val appIcons: Map<String, ByteArray> = emptyMap(),
)

data class PcWindow(
    val id: Long,
    val title: String,
    val app: String,
    val iconKey: String,
    val active: Boolean,
    val minimized: Boolean,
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
            iconPng = decodePng(message.optString("icon")),
        ).takeIf { it.title.isNotBlank() }
    )
    "windows" -> copy(windows = message.optJSONArray("items")?.let { items ->
        (0 until minOf(items.length(), 60)).mapNotNull { i ->
            val w = items.optJSONObject(i) ?: return@mapNotNull null
            PcWindow(
                id = w.optLong("id"),
                title = w.optString("title").take(200),
                app = w.optString("app").take(80),
                iconKey = w.optString("icon").take(40),
                active = w.optBoolean("active"),
                minimized = w.optBoolean("minimized"),
            ).takeIf { it.id != 0L }
        }
    } ?: emptyList())
    "app_icon" -> {
        val key = message.optString("key").take(40)
        val png = decodePng(message.optString("icon"))
        if (key.isEmpty() || png == null || appIcons.size >= 200) this else copy(appIcons = appIcons + (key to png))
    }
    "power_refused" -> copy(notice = "Power controls are turned off on the PC. Turn them on from PadLink's tray icon menu.")
    else -> null
}

private fun decodePng(b64: String): ByteArray? =
    b64.takeIf { it.isNotEmpty() && it.length < 64_000 }?.let { runCatching { java.util.Base64.getDecoder().decode(it) }.getOrNull() }