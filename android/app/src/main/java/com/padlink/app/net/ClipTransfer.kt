package com.padlink.app.net

import org.json.JSONObject
import java.util.Base64

/** Clipboard content going either way. See docs/PROTOCOL.md, "Step 8". */
sealed interface Clip {
    data class Text(val text: String) : Clip
    class Image(val png: ByteArray) : Clip
}

enum class ClipKind(val wire: String) { Text("text"), Image("image") }

/** Something about the clipboard that the UI shows once (not kept in [PcStatus]). */
sealed interface ClipEvent {
    data class Received(val clip: Clip) : ClipEvent
    data object PcClipboardEmpty : ClipEvent
    data class SavedOnPc(val kind: ClipKind) : ClipEvent
}

object ClipLimits {
    const val TEXT_PART = 8_000       // chars; stays inside a 64 KiB frame even if all are escaped as \uXXXX
    const val IMAGE_PART = 40_000     // Base64 chars
    const val MAX_TEXT = 1_000_000
    const val MAX_IMAGE_B64 = 20_000_000
}

/** Splits [clip] into `clip_part` messages for transfer [id]. */
fun clipParts(id: Long, clip: Clip, paste: Boolean = false): List<InputEvent.ClipPart> {
    val (kind, data, size) = when (clip) {
        is Clip.Text -> Triple(ClipKind.Text, clip.text.take(ClipLimits.MAX_TEXT), ClipLimits.TEXT_PART)
        is Clip.Image -> Triple(ClipKind.Image, Base64.getEncoder().encodeToString(clip.png), ClipLimits.IMAGE_PART)
    }
    val chunks = if (data.isEmpty()) listOf("") else data.chunked(size)
    return chunks.mapIndexed { i, chunk -> InputEvent.ClipPart(id, kind, i, chunks.size, chunk, paste) }
}

/** Collects `clip_part` messages back into a [Clip]. Not thread-safe; one per connection. */
class ClipAssembler {
    private var id = Long.MIN_VALUE
    private var kind = ClipKind.Text
    private var parts: Array<String?> = emptyArray()
    private var received = 0
    private var chars = 0L

    /** Returns the finished clip once its last part arrives; null otherwise (or if the message is bad). */
    fun add(message: JSONObject): Clip? {
        val msgId = message.optLong("id")
        val count = message.optInt("count")
        val index = message.optInt("index", -1)
        val kind = ClipKind.entries.firstOrNull { it.wire == message.optString("kind") } ?: return null
        val data = message.optString("data")
        val maxChars = if (kind == ClipKind.Text) ClipLimits.MAX_TEXT else ClipLimits.MAX_IMAGE_B64
        if (count !in 1..(maxChars / 1000 + 1) || index !in 0 until count) return null

        if (msgId != id || count != parts.size || kind != this.kind) { // a new transfer replaces an unfinished one
            id = msgId
            this.kind = kind
            parts = arrayOfNulls(count)
            received = 0
            chars = 0
        }
        if (parts[index] == null) {
            chars += data.length
            if (chars > maxChars) {
                reset()
                return null
            }
            parts[index] = data
            received++
        }
        if (received < parts.size) return null

        val joined = parts.joinToString("") { it!! }
        reset()
        return when (kind) {
            ClipKind.Text -> Clip.Text(joined)
            ClipKind.Image -> runCatching { Clip.Image(Base64.getDecoder().decode(joined)) }.getOrNull()
        }
    }

    private fun reset() {
        id = Long.MIN_VALUE
        parts = emptyArray()
        received = 0
        chars = 0
    }
}
