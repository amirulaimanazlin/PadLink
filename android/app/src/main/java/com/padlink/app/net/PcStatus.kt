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
    /** Album covers (JPEG bytes) by key, the last few tracks'. */
    val art: Map<String, ByteArray> = emptyMap(),
    /** Discord is running on the PC (PC 1.5+): the Discord tab shows only then. */
    val discordRunning: Boolean = false,
    /** A presentation is open on the PC (null: a PC app older than 1.6, which doesn't say: show Slides). */
    val slidesOpen: Boolean? = null,
    /** The PC's speakers and microphones (null until the PC says). */
    val audioDevices: AudioDevices? = null,
    /** Every player on the PC (null if the PC is older than 1.4 and doesn't say). */
    val players: List<MediaPlayer>? = null,
    /** The PC's shutdown timer (null: a PC app older than 1.6.6, which has none). */
    val shutdownTimer: ShutdownTimer? = null,
)

/** [endsAt] = elapsedRealtime when the PC shuts down, or null when no timer runs. */
data class ShutdownTimer(val endsAt: Long?)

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

/**
 * What the PC is playing. [positionMs] (-1 if the player doesn't say) was the position at
 * [receivedAt] (elapsedRealtime); while [playing], it moves on from there.
 */
data class NowPlaying(
    val title: String,
    val artist: String,
    val app: String,
    val playing: Boolean,
    val album: String = "",
    val positionMs: Long = -1,
    val durationMs: Long = -1,
    val receivedAt: Long = 0,
) {
    /** Where the track is now, or -1. */
    fun positionAt(nowMs: Long): Long = when {
        positionMs < 0 -> -1
        !playing -> positionMs
        durationMs > 0 -> minOf(positionMs + (nowMs - receivedAt), durationMs)
        else -> positionMs + (nowMs - receivedAt)
    }
}

/** One app playing (or paused) on the PC; [current] = the one Windows' media keys reach. */
data class MediaPlayer(
    val id: String,
    val info: NowPlaying,
    val current: Boolean = false,
    val canPrevious: Boolean = true,
    val canNext: Boolean = true,
    val canSeek: Boolean = false,
    /** Key of the cover the PC sends as `media_art` ("" = none). */
    val art: String = "",
)

/**
 * Which player the Media tab shows: the one the user picked while it's there; otherwise one
 * that's playing (Windows' current first), else Windows' current, else the first.
 */
fun pickPlayer(players: List<MediaPlayer>, chosenId: String?): MediaPlayer? =
    players.firstOrNull { it.id == chosenId }
        ?: players.firstOrNull { it.current && it.info.playing }
        ?: players.firstOrNull { it.info.playing }
        ?: players.firstOrNull { it.current }
        ?: players.firstOrNull()

/** A PC speaker / headphones or microphone; [isDefault] = what Windows uses now. */
data class AudioDevice(val id: String, val name: String, val isDefault: Boolean)

data class AudioDevices(val outputs: List<AudioDevice>, val inputs: List<AudioDevice>)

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
            album = message.optString("album").take(200),
            positionMs = message.optLong("positionMs", -1),
            durationMs = message.optLong("durationMs", -1),
            receivedAt = nowMs,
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
    "discord_status" -> copy(discordRunning = message.optBoolean("running"))
    "slides_status" -> copy(slidesOpen = message.optBoolean("open"))
    "media_art" -> {
        val key = message.optString("key").take(40)
        val jpeg = decodePng(message.optString("image"))
        if (key.isEmpty() || jpeg == null) this
        else copy(art = (art - key + (key to jpeg)).entries.toList().takeLast(12).associate { it.key to it.value })
    }
    "audio_devices" -> copy(audioDevices = AudioDevices(devices(message, "outputs"), devices(message, "inputs")))
    "media_players" -> copy(players = message.optJSONArray("players")?.let { items ->
        (0 until minOf(items.length(), 10)).mapNotNull { i ->
            val p = items.optJSONObject(i) ?: return@mapNotNull null
            val id = p.optString("id").take(400)
            MediaPlayer(
                id = id,
                info = NowPlaying(
                    title = p.optString("title").take(200),
                    artist = p.optString("artist").take(200),
                    app = p.optString("app").take(60),
                    playing = p.optBoolean("playing"),
                    album = p.optString("album").take(200),
                    positionMs = p.optLong("positionMs", -1),
                    durationMs = p.optLong("durationMs", -1),
                    receivedAt = nowMs,
                ),
                current = p.optBoolean("current"),
                canPrevious = p.optBoolean("canPrevious", true),
                canNext = p.optBoolean("canNext", true),
                canSeek = p.optBoolean("canSeek"),
                art = p.optString("art").take(40),
            ).takeIf { p.has("id") }
        }
    } ?: emptyList())
    "shutdown_timer_status" -> {
        val left = message.optLong("secondsLeft", -1)
        copy(shutdownTimer = ShutdownTimer(if (left < 0) null else nowMs + left * 1000))
    }
    "power_refused" -> copy(notice = "Power controls are turned off on the PC. Turn them on from PadLink's tray icon menu.")
    "discord_result" -> message.optString("message").takeIf { it.isNotBlank() }?.let { copy(notice = it) }
    else -> null
}

private fun decodePng(b64: String): ByteArray? =
    b64.takeIf { it.isNotEmpty() && it.length < 64_000 }?.let { runCatching { java.util.Base64.getDecoder().decode(it) }.getOrNull() }
private fun devices(message: JSONObject, name: String): List<AudioDevice> {
    val items = message.optJSONArray(name) ?: return emptyList()
    return (0 until minOf(items.length(), 40)).mapNotNull { i ->
        val d = items.optJSONObject(i) ?: return@mapNotNull null
        AudioDevice(d.optString("id").take(400), d.optString("name").take(120), d.optBoolean("default"))
            .takeIf { it.id.isNotEmpty() }
    }
}
