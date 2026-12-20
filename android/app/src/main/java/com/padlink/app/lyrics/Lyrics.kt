package com.padlink.app.lyrics

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** One timed line of a song: shown from [timeMs] until the next line. */
data class LyricLine(val timeMs: Long, val text: String)

sealed interface Lyrics {
    /** Timed lines, so the current one can be highlighted as the song plays. */
    data class Synced(val lines: List<LyricLine>) : Lyrics
    data class Plain(val text: String) : Lyrics
    data object Instrumental : Lyrics
    data object NotFound : Lyrics
}

/** Parses LRC ("[01:02.34] words"); lines can carry several times. Sorted by time. */
fun parseLrc(lrc: String): List<LyricLine> {
    val time = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]""")
    val lines = ArrayList<LyricLine>()
    for (raw in lrc.lineSequence()) {
        val stamps = time.findAll(raw).toList()
        if (stamps.isEmpty()) continue
        val text = raw.substring(stamps.last().range.last + 1).trim()
        for (m in stamps) {
            val (min, sec, frac) = m.destructured
            val fracMs = when (frac.length) {
                0 -> 0
                1 -> frac.toInt() * 100
                2 -> frac.toInt() * 10
                else -> frac.take(3).toInt()
            }
            lines += LyricLine(min.toLong() * 60_000 + sec.toLong() * 1000 + fracMs, text)
        }
    }
    return lines.sortedBy { it.timeMs }
}

/** Index of the line being sung at [positionMs], or -1 before the first. */
fun currentLine(lines: List<LyricLine>, positionMs: Long): Int {
    if (positionMs < 0) return -1
    var lo = 0
    var hi = lines.lastIndex
    var found = -1
    while (lo <= hi) {
        val mid = (lo + hi) ushr 1
        if (lines[mid].timeMs <= positionMs) {
            found = mid
            lo = mid + 1
        } else {
            hi = mid - 1
        }
    }
    return found
}

/** "Song (feat. X) - Remastered 2011" → "Song": a second try when the exact title isn't found. */
fun simplifyTitle(title: String): String = title
    .replace(Regex("""\s*[(\[](feat\.?|ft\.?|with|from|official|remaster|live|lyrics?|explicit|clean|radio edit|\d{4} remaster)[^)\]]*[)\]]""", RegexOption.IGNORE_CASE), "")
    .replace(Regex("""\s+-\s+.*(remaster|version|edit|live|mix|mono|stereo).*$""", RegexOption.IGNORE_CASE), "")
    .trim()

/**
 * Looks lyrics up on LRCLIB (lrclib.net), a free, open lyrics database. Only the song's title,
 * artist, album and length are sent, and only when the lyrics are opened.
 */
object LyricsClient {
    private const val BASE = "https://lrclib.net/api"
    private val cache = object : LinkedHashMap<String, Lyrics>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Lyrics>?) = size > 30
    }

    /** Blocking (call off the main thread). Throws IOException if LRCLIB can't be reached. */
    fun fetch(title: String, artist: String, album: String, durationMs: Long): Lyrics {
        val key = "$title\u0000$artist"
        synchronized(cache) { cache[key] }?.let { return it }

        val seconds = if (durationMs > 0) durationMs / 1000 else -1
        val result = exact(title, artist, album, seconds)
            ?: search(title, artist, seconds)
            ?: simplifyTitle(title).takeIf { it.isNotBlank() && it != title }?.let { search(it, artist, seconds) }
            ?: Lyrics.NotFound
        synchronized(cache) { cache[key] = result }
        return result
    }

    private fun exact(title: String, artist: String, album: String, seconds: Long): Lyrics? {
        if (artist.isBlank()) return null
        val query = buildString {
            append("track_name=").append(enc(title))
            append("&artist_name=").append(enc(artist))
            if (album.isNotBlank()) append("&album_name=").append(enc(album))
            if (seconds > 0) append("&duration=").append(seconds)
        }
        val body = get("$BASE/get?$query") ?: return null
        return toLyrics(JSONObject(body))
    }

    private fun search(title: String, artist: String, seconds: Long): Lyrics? {
        val query = "track_name=${enc(title)}" + if (artist.isNotBlank()) "&artist_name=${enc(artist)}" else ""
        val body = get("$BASE/search?$query") ?: return null
        val items = JSONArray(body)
        val candidates = (0 until items.length()).mapNotNull { items.optJSONObject(it) }
            // Same song, near enough the same length (different versions differ by more).
            .filter { seconds <= 0 || it.optDouble("duration", 0.0).let { d -> d <= 0 || kotlin.math.abs(d - seconds) <= 4 } }
        val best = candidates.firstOrNull { it.optString("syncedLyrics").isNotBlank() }
            ?: candidates.firstOrNull { it.optString("plainLyrics").isNotBlank() || it.optBoolean("instrumental") }
            ?: return null
        return toLyrics(best)
    }

    private fun toLyrics(o: JSONObject): Lyrics? {
        if (o.optBoolean("instrumental")) return Lyrics.Instrumental
        val synced = o.optString("syncedLyrics").takeIf { it.isNotBlank() && it != "null" }?.let(::parseLrc)
        if (!synced.isNullOrEmpty()) return Lyrics.Synced(synced)
        val plain = o.optString("plainLyrics").takeIf { it.isNotBlank() && it != "null" }
        return plain?.let { Lyrics.Plain(it.trim()) }
    }

    /** The body, or null for "not found". */
    private fun get(url: String): String? {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 8_000
            c.readTimeout = 8_000
            // LRCLIB asks apps to say who they are.
            c.setRequestProperty("User-Agent", "PadLink (https://github.com/amirulaimanazlin/PhoneMouse)")
            return when (c.responseCode) {
                200 -> c.inputStream.bufferedReader().use { it.readText() }
                404 -> null
                else -> throw IOException("LRCLIB answered ${c.responseCode}")
            }
        } finally {
            c.disconnect()
        }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
}
