package com.padlink.app.companion

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import com.padlink.app.net.PcConnection
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject
import java.io.IOException
import java.util.Base64

/** What the Screen tab shows. */
data class ScreenState(
    val picture: Bitmap? = null,
    /** elapsedRealtime when [picture] arrived. */
    val takenAt: Long = 0,
    val monitor: Int = 0,
    val monitors: Int = 1,
    val loading: Boolean = false,
    val problem: String? = null,
)

/** Still pictures of the PC's screen, on request. See docs/PROTOCOL.md, "Screen snapshots". */
class ScreenPeek(private val connection: PcConnection) {
    private val _state = MutableStateFlow(ScreenState())
    val state: StateFlow<ScreenState> = _state.asStateFlow()

    private var id = ""
    private val parts = ArrayList<String>()

    /** Asks for a picture of screen [monitor] (−1: the one with the mouse). Call off the main thread. */
    fun request(monitor: Int = -1) {
        _state.update { it.copy(loading = true, problem = null) }
        try {
            connection.sendNow(JSONObject().put("type", "screen_peek").put("monitor", monitor))
        } catch (e: IOException) {
            _state.update { it.copy(loading = false, problem = "Not connected to the PC.") }
        }
    }

    /** Messages from the PC (on the connection's thread); true if it was one of ours. */
    fun handle(m: JSONObject): Boolean {
        when (m.optString("type")) {
            "screen_denied" -> _state.update { it.copy(loading = false, problem = m.optString("message").take(200)) }
            "screen_shot" -> receive(m)
            else -> return false
        }
        return true
    }

    private fun receive(m: JSONObject) {
        val count = m.optInt("parts", 0)
        val part = m.optInt("part", -1)
        if (count !in 1..MAX_PARTS) return
        if (part == 0) { id = m.optString("id"); parts.clear() }
        if (m.optString("id") != id || part != parts.size) return
        parts += m.optString("data")
        if (parts.size < count) return
        val bytes = runCatching { Base64.getDecoder().decode(parts.joinToString("")) }.getOrNull()
        parts.clear()
        val picture = bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
        _state.update {
            if (picture == null) it.copy(loading = false, problem = "The picture didn't arrive in one piece.")
            else ScreenState(picture, SystemClock.elapsedRealtime(), m.optInt("monitor"), m.optInt("monitors", 1).coerceAtLeast(1))
        }
    }

    private companion object {
        /** 48 000 characters each: about 2 MB of picture at most. */
        const val MAX_PARTS = 60
    }
}
